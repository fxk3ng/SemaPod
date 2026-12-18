/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.llm.InMemoryLlmCache
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.stages.AnalysedAudio
import app.semapod.sema.core.pipeline.stages.AsrStage
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.pipeline.stages.PcmUntil
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.StageRecord
import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class SpotPrintsTest {
    private val fs = 16_000

    /** Three random tones, new every 100 ms: deterministic "music" per seed, computed per sample. */
    private inner class Tones(private val seed: Int) {
        private var segment = -1L
        private val f = DoubleArray(3)

        operator fun get(i: Long): Float {
            val k = i / (fs / 10)
            if (k != segment) {
                val r = Random(seed * 1_000_003 + k.toInt())
                for (j in f.indices) f[j] = 200.0 + r.nextDouble() * 3_600
                segment = k
            }
            return 0.1f * f.sumOf { sin(2 * PI * it * i / fs) }.toFloat()
        }
    }

    /**
     * [ms] of show [show]'s own tones, with the 30 s spot (seed [SPOT]) laid in at each of [at] (ms), scaled by
     * [gains]. Synthesised on read: a long episode needs no memory.
     */
    private fun episode(show: Int, ms: Long, at: List<Long> = emptyList(), gains: List<Float> = at.map { 1f }) =
        object : PcmSource {
            override val sampleRate = fs
            override val durationMs = ms

            private val starts = LongArray(at.size) { at[it] * fs / 1_000 }
            private val spotSamples = SPOT_MS * fs / 1_000
            private val own = Tones(show)
            private val spot = Tones(SPOT)

            override suspend fun read(range: TimeRange): FloatArray {
                val from = range.startMs * fs / 1_000
                val to = minOf(range.endMs, ms) * fs / 1_000
                return FloatArray((to - from).coerceAtLeast(0).toInt()) { k ->
                    val i = from + k
                    var hit = -1
                    for (j in starts.indices) if (i >= starts[j] && i < starts[j] + spotSamples) hit = j
                    if (hit < 0) own[i] else gains[hit] * spot[i - starts[hit]]
                }
            }
        }

    @Test
    fun fftMatchesTheDefinition() {
        val n = 16
        val x = FloatArray(n) { sin(2 * PI * 3 * it / n).toFloat() + 0.5f * (it % 3) }
        val re = x.copyOf()
        val im = FloatArray(n)
        Fft(n).transform(re, im)
        for (k in 0 until n) {
            var r = 0.0
            var i = 0.0
            for (t in 0 until n) {
                r += x[t] * cos(2 * PI * k * t / n)
                i -= x[t] * sin(2 * PI * k * t / n)
            }
            assertEquals(sqrt(r * r + i * i), sqrt((re[k] * re[k] + im[k] * im[k]).toDouble()), 1e-4)
        }
    }

    /** The second spot sits past 17.5 min, where frame numbers once overflowed a packed Int (fixed 2026-12-07). */
    @Test
    fun aSpotIsFoundAgainInAnotherEpisodeWithItsEdgesAndAtHalfTheLevel() = runTest(timeout = 3.minutes) {
        val a = episode(1, 120_000, listOf(37_312))
        val print = SpotPrint("Acme", (SPOT_MS / Landmarks.HOP_MS).toInt(), Landmarks.of(a, TimeRange(37_312, 67_312)))
        assertTrue(print.prints.size > 300, "${print.prints.size} landmarks")

        val at = listOf(10_016L, 1_210_048L)
        val hits = SpotPrints.scan(Landmarks.of(episode(2, 1_260_000, at, listOf(0.5f, 1f))), listOf(print))
        assertEquals(2, hits.size, "$hits")
        at.zip(hits).forEach { (t, h) ->
            assertTrue(abs(h.startMs - t) <= 100, "start ${h.startMs} vs $t")
            assertTrue(abs(h.endMs - (t + SPOT_MS)) <= 100, "end ${h.endMs} vs ${t + SPOT_MS}")
            assertEquals("Acme", h.sponsor)
        }
        assertTrue(SpotPrints.scan(Landmarks.of(episode(3, 200_000)), listOf(print)).isEmpty())
    }

    @Test
    fun printsAndHitsSurviveStorage() = runTest {
        val p = SpotPrint(null, 937, Landmarks.of(episode(SPOT, SPOT_MS)))
        val back = SpotPrints.decode(SpotPrints.encode(listOf(p))).single()
        assertEquals(null, back.sponsor)
        assertEquals(937, back.frames)
        assertTrue(
            p.prints.hashes.contentEquals(back.prints.hashes) && p.prints.frames.contentEquals(back.prints.frames),
        )
        val hits = listOf(SpotHit(1, 9_000, "X", 40))
        assertEquals(hits, SpotPrints.decodeHits(SpotPrints.encodeHits(hits)))
        assertTrue(SpotPrints.decode("nonsense").isEmpty())
    }

    @Test
    fun onlySkippedSpotsFoundInTheEpisodeItselfAreRemembered() {
        val ad = AdSegment(0, 30_000, AdType.HOST_READ, "A", 0.8f, setOf("llm"))
        assertTrue(SpotPrints.printable(ad))
        assertTrue(!SpotPrints.printable(ad.copy(confidence = 0.75f)))
        assertTrue(!SpotPrints.printable(ad.copy(signals = setOf(AdFusion.BETWEEN))))
        assertTrue(!SpotPrints.printable(ad.copy(signals = setOf(SpotPrints.SIGNAL))))
        assertTrue(!SpotPrints.printable(ad.copy(type = AdType.DAI)))
        assertTrue(!SpotPrints.printable(ad.copy(endMs = 600_000)))
    }

    /** Episode 1's skipped spot is printed; episode 2, with no words yet, gets it as an ad from SPOTS and ADS. */
    @Test
    fun printedInOneEpisodeAndSkippedInTheNextBeforeItHasAnyWords() = runTest {
        val audio = mapOf(1L to episode(1, 120_000, listOf(40_000)), 2L to episode(2, 150_000, listOf(90_016)))
        val pcm = object : PcmStore {
            override val decoderId = "fake"

            override suspend fun fingerprint(episodeId: Long) = "fp$episodeId"

            override suspend fun open(episodeId: Long) = audio.getValue(episodeId)

            override suspend fun release(episodeId: Long) = Unit
        }
        val sem = InMemorySem()
        sem.saveAds(1, listOf(AdSegment(40_000, 70_000, AdType.HOST_READ, "Acme", 0.85f, setOf("llm"))), record("ads"))
        assertIs<PipelineOutcome.Done>(PipelineRunner(listOf(PrintStage(pcm)), sem, InMemoryChunks()) { 1L }.run(1))

        val library = object : SpotLibrary {
            override suspend fun hasPrints(episodeId: Long) = true

            override suspend fun prints(episodeId: Long) =
                SpotPrints.decode(sem.artifact(1, SpotPrints.ARTIFACT_KEY)).also { assertEquals(1, it.size) }
        }
        val stages = listOf(SpotStage(pcm, library), AdStage(llm = noLlm(), router = noRouter()))
        assertIs<PipelineOutcome.Done>(PipelineRunner(stages, sem, InMemoryChunks()) { 2L }.run(2))
        val ad = sem.load(2).ads.single()
        assertTrue(abs(ad.startMs - 90_016) <= 100 && abs(ad.endMs - 120_016) <= 100, "$ad")
        assertEquals(setOf(SpotPrints.SIGNAL), ad.signals)
        assertEquals(SpotPrints.CONFIDENCE, ad.confidence)
    }

    /** S5-55: with the audio gone there is nothing to take prints of, and the episode is done all the same. */
    @Test
    fun withoutTheAudioNoPrintsAreTaken() = runTest {
        val pcm = object : PcmStore {
            override val decoderId = "fake"

            override suspend fun fingerprint(episodeId: Long) = "fp$episodeId"

            override suspend fun hasAudio(episodeId: Long) = false

            override suspend fun open(episodeId: Long): PcmSource = error("gone")

            override suspend fun release(episodeId: Long) = Unit
        }
        val sem = InMemorySem()
        sem.saveAds(1, listOf(AdSegment(40_000, 70_000, AdType.HOST_READ, "Acme", 0.85f, setOf("llm"))), record("ads"))
        assertIs<PipelineOutcome.Done>(PipelineRunner(listOf(PrintStage(pcm)), sem, InMemoryChunks()) { 1L }.run(1))
        assertEquals(emptyList(), SpotPrints.decode(sem.artifact(1, SpotPrints.ARTIFACT_KEY)))
        assertEquals("skip:no audio", sem.load(1).stages.getValue("prints").modelId)
    }

    /** S3-01j: a remembered spot in the next episode's head is an early ad before anything else ran. */
    @Test
    fun aRememberedSpotInTheHeadIsAnEarlyAdFirst() = runTest {
        val audio = mapOf(1L to episode(1, 120_000, listOf(40_000)), 2L to episode(2, 150_000, listOf(90_016)))
        val pcm = object : PcmStore {
            override val decoderId = "fake"

            override suspend fun fingerprint(episodeId: Long) = "fp$episodeId"

            override suspend fun open(episodeId: Long) = audio.getValue(episodeId)

            override suspend fun release(episodeId: Long) = Unit
        }
        val sem = InMemorySem()
        sem.saveAds(1, listOf(AdSegment(40_000, 70_000, AdType.HOST_READ, "Acme", 0.85f, setOf("llm"))), record("ads"))
        assertIs<PipelineOutcome.Done>(PipelineRunner(listOf(PrintStage(pcm)), sem, InMemoryChunks()) { 1L }.run(1))
        val library = object : SpotLibrary {
            override suspend fun hasPrints(episodeId: Long) = true

            override suspend fun prints(episodeId: Long) = SpotPrints.decode(sem.artifact(1, SpotPrints.ARTIFACT_KEY))
        }
        val ads = AdStage(llm = noLlm(), router = noRouter())
        val head = HeadStage(pcm, library, AsrStage(noRouter(), pcm), EarlyAds { ctx, w -> ads.early(ctx, w) })
        assertIs<PipelineOutcome.Done>(PipelineRunner(listOf(head), sem, InMemoryChunks()) { 2L }.run(2))

        val model = sem.load(2)
        val ad = model.ads.single()
        assertTrue(abs(ad.startMs - 90_016) <= 100 && abs(ad.endMs - 120_016) <= 100, "$ad")
        assertEquals("spots", model.stages.getValue("head").modelId)
        assertEquals("early:spots", model.stages.getValue("ads").modelId)
        assertEquals(HeadStage.HEAD_HASH, model.stages.getValue("spots").inputHash) // SPOTS still scans it all
    }

    /** S5-77: the show's first prints don't send a finished episode's head through the early ad pass again. */
    @Test
    fun aFinishedEpisodesHeadStaysWhenTheLibraryGetsItsFirstPrints() = runTest {
        val pcm = object : PcmStore {
            override val decoderId = "fake"

            override suspend fun fingerprint(episodeId: Long) = "fp"

            override suspend fun open(episodeId: Long): PcmSource = episode(1, 60_000)

            override suspend fun release(episodeId: Long) = Unit
        }
        var library = emptyList<SpotPrint>()
        val spots = object : SpotLibrary {
            override suspend fun hasPrints(episodeId: Long) = library.isNotEmpty()

            override suspend fun prints(episodeId: Long) = library
        }
        val head = HeadStage(pcm, spots, AsrStage(noRouter(), pcm), null)
        val sem = InMemorySem()
        suspend fun run() = PipelineRunner(listOf(head), sem, InMemoryChunks()) { 1L }.run(1)
        run()
        val first = sem.stages(1).getValue("head")
        library = listOf(SpotPrint("A", 10, Prints(IntArray(SPOT) { it }, IntArray(SPOT))))
        sem.saveAds(1, emptyList(), StageRecord("ads", "early:gemini-nano-mlkit", 1, "early", 1))
        run() // ADS only had its early pass: the head is looked at again
        val second = sem.stages(1).getValue("head")
        assertEquals("spots", second.modelId)
        library = emptyList()
        sem.saveAds(1, emptyList(), record("ads"))
        run() // the whole episode searched: the head stays, whatever the library says
        assertEquals(second, sem.stages(1).getValue("head"))
        assertEquals(first.stageVersion, second.stageVersion)
    }

    /**
     * A library that grows doesn't re-scan an episode; one that was empty does, once it has prints. Without prints the
     * episode's own print is still made (S5-71).
     */
    @Test
    fun aGrowingLibraryDoesNotRescanButAnEmptyOneDoesOnceItHasPrints() = runTest {
        var opens = 0
        val pcm = object : PcmStore {
            override val decoderId = "fake"

            override suspend fun fingerprint(episodeId: Long) = "fp"

            override suspend fun open(episodeId: Long): PcmSource = episode(1, 60_000).also { opens++ }

            override suspend fun release(episodeId: Long) = Unit
        }
        var library = emptyList<SpotPrint>()
        val stage = SpotStage(
            pcm,
            object : SpotLibrary {
                override suspend fun hasPrints(episodeId: Long) = library.isNotEmpty()

                override suspend fun prints(episodeId: Long) = library
            },
        )
        val sem = InMemorySem()
        suspend fun run() = PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 1L }.run(1)
        run()
        assertEquals("landmarks", sem.stages(1).getValue("spots").modelId)
        assertEquals(60_000, EpisodePrint.decode(sem.artifact(1, StreamMatch.PRINT_KEY))?.durationMs)
        assertEquals(1, opens)
        val print = SpotPrint("A", 10, Prints(IntArray(SPOT) { it }, IntArray(SPOT)))
        library = listOf(print)
        run() // the first prints: scanned
        assertEquals(2, opens)
        library = listOf(print, print)
        run() // more prints: not scanned again
        assertEquals(2, opens)
    }

    /** A result of version 1 (before the episode's own print) stays: ADS and all after it would run again. */
    @Test
    fun aResultWithoutThePrintStays() = runTest {
        var opens = 0
        val pcm = object : PcmStore {
            override val decoderId = "fake"

            override suspend fun fingerprint(episodeId: Long) = "fp"

            override suspend fun open(episodeId: Long): PcmSource = episode(1, 60_000).also { opens++ }

            override suspend fun release(episodeId: Long) = Unit
        }
        val library = object : SpotLibrary {
            override suspend fun hasPrints(episodeId: Long) = false

            override suspend fun prints(episodeId: Long) = emptyList<SpotPrint>()
        }
        val sem = InMemorySem()
        PipelineRunner(listOf(SpotStage(pcm, library)), sem, InMemoryChunks()) { 1L }.run(1)
        val hash = sem.stages(1).getValue("spots").inputHash
        sem.saveArtifact(1, SpotPrints.HITS_KEY, "[]", StageRecord("spots", "skip:no prints", 1, hash, 1))
        PipelineRunner(listOf(SpotStage(pcm, library)), sem, InMemoryChunks()) { 1L }.run(1)
        assertEquals(1, opens)
        assertEquals(1, sem.stages(1).getValue("spots").stageVersion)
    }

    private companion object {
        const val SPOT = 99
        const val SPOT_MS = 30_000L
    }

    /**
     * S5-27b: a stream's cached start grows. The first look-ahead stops before a remembered spot; the next, on the
     * longer start, finds it at its place in the stream, and records how far it got and the stream's length.
     */
    @Test
    fun theLookAheadFindsASpotOnceTheCachedStartReachesIt() = runTest(timeout = 2.minutes) {
        val first = episode(1, 120_000, listOf(40_000))
        val stream = episode(2, 400_000, listOf(250_016))
        var cachedMs = 200_000L
        val pcm = object : PcmStore {
            override val decoderId = "fake"

            override suspend fun fingerprint(episodeId: Long) = "fp$episodeId:$cachedMs"

            override suspend fun sourceBytes(episodeId: Long) = 6_400_000L

            override suspend fun open(episodeId: Long): PcmSource =
                if (episodeId == 1L) first else PcmUntil(stream, cachedMs)

            override suspend fun release(episodeId: Long) = Unit
        }
        val sem = InMemorySem()
        sem.saveAds(1, listOf(AdSegment(40_000, 70_000, AdType.HOST_READ, "Acme", 0.85f, setOf("llm"))), record("ads"))
        assertIs<PipelineOutcome.Done>(PipelineRunner(listOf(PrintStage(pcm)), sem, InMemoryChunks()) { 1L }.run(1))
        val library = object : SpotLibrary {
            override suspend fun hasPrints(episodeId: Long) = true

            override suspend fun prints(episodeId: Long) = SpotPrints.decode(sem.artifact(1, SpotPrints.ARTIFACT_KEY))
        }
        val ads = AdStage(llm = noLlm(), router = noRouter())
        val ahead = AheadStage(pcm, library, AsrStage(noRouter(), pcm), EarlyAds { ctx, w -> ads.early(ctx, w) })
        val runner = PipelineRunner(listOf(ahead), sem, InMemoryChunks()) { 2L }

        assertIs<PipelineOutcome.Done>(runner.run(2))
        assertTrue(sem.load(2).ads.isEmpty())
        assertEquals("200000", sem.artifact(2, AheadStage.UNTIL_KEY))

        cachedMs = 400_000L
        assertIs<PipelineOutcome.Done>(runner.run(2))
        val model = sem.load(2)
        val ad = model.ads.single()
        assertTrue(abs(ad.startMs - 250_016) <= 100 && abs(ad.endMs - 280_016) <= 100, "$ad")
        assertEquals("ahead:spots", model.stages.getValue("head").modelId)
        assertEquals("400000", sem.artifact(2, AheadStage.UNTIL_KEY))
        assertEquals("6400000", sem.artifact(2, AnalysedAudio.KEY))
    }

    @Test
    fun overlappingScansKeepTheStrongerHitOfASpotAndEveryOtherOne() {
        val earlier = listOf(SpotHit(10_000, 40_000, "Acme", 50), SpotHit(100_000, 130_000, "Beta", 80))
        val fresh = listOf(SpotHit(10_016, 40_016, "Acme", 200), SpotHit(100_000, 130_000, "Beta", 40))
        assertEquals(
            listOf(SpotHit(10_016, 40_016, "Acme", 200), SpotHit(100_000, 130_000, "Beta", 80)),
            AheadStage.merge(earlier, fresh),
        )
        assertEquals(earlier, AheadStage.merge(earlier, emptyList()))
    }

    private fun record(stage: String) = StageRecord(stage, "test", 1, "h", 1)

    private fun noRouter() = DefaultCapabilityRouter(AiProviders())

    private fun noLlm() = LlmRunner(noRouter(), InMemoryLlmCache())
}
