/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.AsrEngine
import app.semapod.ai.api.AsrOptions
import app.semapod.ai.api.AsrQuality
import app.semapod.ai.api.AsrSegment
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.Support
import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import app.semapod.ai.fake.SilentPcmSource
import app.semapod.sema.core.ads.EarlyAds
import app.semapod.sema.core.ads.HeadStage
import app.semapod.sema.core.ads.SpotHit
import app.semapod.sema.core.ads.SpotLibrary
import app.semapod.sema.core.ads.SpotPrints
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.PublisherTranscriptSource
import app.semapod.sema.core.pipeline.SourceInput
import app.semapod.sema.core.pipeline.SourceStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** S2-04 with a real-recognizer shape: sessions over several windows, the feed's language, resume, no recognizer. */
class AsrStageTest {
    private val sem = InMemorySem()
    private val chunks = InMemoryChunks()
    private var audible = false
    private var fingerprint = "fp"
    private val pcm = object : PcmStore {
        override val decoderId = "fake-decoder"

        override suspend fun fingerprint(episodeId: Long) = fingerprint

        override suspend fun open(episodeId: Long): PcmSource = if (audible) Loud else SilentPcmSource(DURATION_MS)

        override suspend fun release(episodeId: Long) = Unit
    }

    /** −20 dBFS everywhere: every window is "audible". */
    private object Loud : PcmSource {
        override val sampleRate = 16_000
        override val durationMs = DURATION_MS

        override suspend fun read(range: TimeRange) =
            FloatArray(((range.endMs - range.startMs) * sampleRate / 1_000).toInt()) { 0.1f }
    }

    /** A word a second, in file time from where it's fed up to the end of the audio it was given, like ML Kit. */
    private class Recognizer(
        val lang: String = "en",
        val failAfterSegments: Int? = null,
        /** Returns nothing at all on this call (1-based), like a recognizer that died quietly. */
        val deadOnCall: Int? = null,
        /** No words in here (ms), on every call: a music bed. */
        val mute: LongRange? = null,
        /** No words in here on the first [lostCalls] calls: a stretch the recognizer lost without an error. */
        val lost: LongRange? = null,
        val lostCalls: Int = 3,
    ) : AsrEngine {
        override val id = "rec"
        override val tier = ProviderTier.OS
        val calls = mutableListOf<Triple<Long, Long, String?>>()
        val qualities = mutableListOf<AsrQuality>()

        override suspend fun supports(lang: LanguageTag?) = if (lang?.language ==
            this.lang
        ) {
            Support.FULL
        } else {
            Support.NONE
        }

        override fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment> = flow {
            calls += Triple(opts.resumeFromMs, audio.durationMs, opts.language?.value)
            qualities += opts.quality
            if (calls.size == deadOnCall) return@flow
            val starts = (opts.resumeFromMs until audio.durationMs step WORD_MS)
                .filter { it % WORD_MS == 0L && (mute == null || it !in mute) }
                .filter { lost == null || calls.size > lostCalls || it !in lost }
            starts.chunked(SEGMENT_WORDS).forEachIndexed { i, seg ->
                if (failAfterSegments != null && calls.size > 1 && i >= failAfterSegments) {
                    throw AiUnavailableException(AiUnavailableException.Reason.BUSY, "error response")
                }
                emit(AsrSegment(seg.map { Word("w$it", it, it + 600, 0.8f) }, LanguageTag.of(lang), isFinal = true))
            }
        }
    }

    private suspend fun run(
        rec: Recognizer,
        feedLanguage: String? = "en",
        knownDurationMs: Long = DURATION_MS,
        early: EarlyAds? = null,
        quality: AsrQuality = AsrQuality.BEST,
    ): PipelineOutcome {
        val router = DefaultCapabilityRouter(AiProviders(asr = listOf(rec)))
        val source = PublisherTranscriptSource { SourceInput(null, knownDurationMs, language = feedLanguage) }
        val stages = listOf(SourceStage(source), AsrStage(router, pcm, source, early) { quality })
        return PipelineRunner(stages, sem, chunks) { 1L }.run(EP)
    }

    private val expected = (0 until DURATION_MS step WORD_MS).map { "w$it" }

    @Test
    fun consecutiveWindowsShareASessionAndEveryWordComesOnceInTheFeedLanguage() = runTest {
        val rec = Recognizer()
        assertIs<PipelineOutcome.Done>(run(rec))
        // 50 windows of 30 s → sessions of 20, 20, 10, each fed from 2 s before its first window.
        assertEquals(
            listOf<Triple<Long, Long, String?>>(
                Triple(0L, 602_000L, "en"),
                Triple(598_000L, 1_202_000L, "en"),
                Triple(1_198_000L, DURATION_MS, "en"),
            ),
            rec.calls,
        )
        assertEquals(expected, sem.load(EP).words.map { it.text })
        assertTrue(sem.load(EP).words.all { it.lang == "en" })
        assertEquals("rec", sem.stages(EP).getValue("asr").modelId)
    }

    /** S2-04j: the player corrects the duration on first play; that changes SOURCE, not what the words are. */
    @Test
    fun aFinishedTranscriptSurvivesANewDurationButNotNewAudio() = runTest {
        assertIs<PipelineOutcome.Done>(run(Recognizer(), knownDurationMs = 1_400_000))
        val source = sem.stages(EP).getValue(StageId.SOURCE.key)
        val again = Recognizer()
        assertIs<PipelineOutcome.Done>(run(again, knownDurationMs = DURATION_MS))
        assertTrue(again.calls.isEmpty(), "recognised again: ${again.calls}")
        assertEquals(expected, sem.load(EP).words.map { it.text })

        // S5-60: SOURCE itself no longer changes with the length.
        assertEquals(source, sem.stages(EP).getValue(StageId.SOURCE.key))

        fingerprint = "fp2" // re-downloaded audio, with a run started by another change (in the app: DECODE's)
        val asr = sem.stages(EP).getValue(StageId.ASR.key)
        sem.saveStage(EP, asr.copy(inputHash = "upstream changed"))
        val fresh = Recognizer()
        assertIs<PipelineOutcome.Done>(run(fresh, knownDurationMs = 1_300_000))
        assertEquals(3, fresh.calls.size)
    }

    /**
     * S3-01h: with a spot remembered at 700–730 s, the windows of the first and last 3 minutes and around the spot
     * are recognised first; the early ad pass gets the spot alone, then the head's words, then all regions' words;
     * then the rest.
     */
    @Test
    fun theLikelyAdRegionsAreRecognisedFirstAndHandedToTheEarlyAdPass() = runTest {
        val spot = listOf(SpotHit(700_000, 730_000, "Acme", 99))
        sem.saveArtifact(EP, SpotPrints.HITS_KEY, SpotPrints.encodeHits(spot), StageRecord("spots", "l", 1, "h", 1))
        val seen = mutableListOf<List<SemWord>>()
        val rec = Recognizer()
        assertIs<PipelineOutcome.Done>(
            run(rec, early = { _, words ->
                seen += words
                emptyList()
            }),
        )
        // S2-04i: the ad regions are always fast; the rest follows the setting (here Best).
        assertEquals(List(3) { AsrQuality.FAST } + List(2) { AsrQuality.BEST }, rec.qualities)

        // Windows 0–6 (to 3 min), 22–25 (680–750 s ± overlap), 43–49 (the last 3 min), then 7–21 and 26–42.
        assertEquals(listOf(0L, 658_000L, 1_288_000L, 208_000L, 778_000L), rec.calls.map { it.first })
        assertEquals(3, seen.size)
        assertTrue(seen[0].isEmpty())
        assertEquals(210, seen[1].size) // the head, to the end of window 6
        val first = seen[2].map { it.startMs }
        assertTrue(first.all { it < 210_000 || it in 660_000 until 780_000 || it >= 1_290_000 }, "$first")
        assertEquals(210 + 120 + 210, first.size)
        assertEquals(expected, sem.load(EP).words.map { it.text })
    }

    /**
     * An early ad that runs to a region's edge grows the region by a minute, until the ad ends inside: here the
     * head (to 3:30 with its last window) twice, to 4:00 and 5:00; the ad ends at 3:58.
     */
    @Test
    fun aRegionGrowsWhileAnEarlyAdRunsToItsEdge() = runTest {
        val rec = Recognizer()
        val early = EarlyAds { _, words ->
            val reach = words.filter { it.startMs < 400_000 }.maxOfOrNull { it.endMs } ?: 0
            if (reach < 150_000) {
                emptyList()
            } else {
                listOf(AdSegment(150_000, minOf(reach, 238_000), AdType.HOST_READ, "Acme", 0.9f, setOf("llm")))
            }
        }
        assertIs<PipelineOutcome.Done>(run(rec, early = early))
        // Head 0–6, tail 43–49, grown 7–8 then 9–10 (window 10 hears from 4:58; all fast), then 11–30 and 31–42.
        assertEquals(listOf(0L, 1_288_000L, 208_000L, 268_000L, 328_000L, 928_000L), rec.calls.map { it.first })
        assertEquals(List(4) { AsrQuality.FAST } + List(2) { AsrQuality.BEST }, rec.qualities)
        assertEquals(expected, sem.load(EP).words.map { it.text })
    }

    /**
     * S3-01j: HEAD recognises the first three minutes (windows 0–6) and hands them to the early pass before ASR
     * starts; ASR keeps those windows and goes on with the tail region and the rest.
     */
    @Test
    fun theHeadIsRecognisedBeforeTheRestAndNotAgain() = runTest {
        val seen = mutableListOf<Int>()
        val early = EarlyAds { _, words ->
            seen += words.size
            emptyList()
        }
        val rec = Recognizer()
        val router = DefaultCapabilityRouter(AiProviders(asr = listOf(rec)))
        val source = PublisherTranscriptSource { SourceInput(null, DURATION_MS, language = "en") }
        val asr = AsrStage(router, pcm, source, early) { AsrQuality.BEST }
        val head = HeadStage(pcm, SpotLibrary.NONE, asr, early)
        val runner = PipelineRunner(listOf(SourceStage(source), head, asr), sem, chunks) { 1L }
        assertIs<PipelineOutcome.Done>(runner.run(EP))

        assertEquals("asr", sem.stages(EP).getValue("head").modelId)
        // HEAD: windows 0–6 from 0 s. ASR: the tail (43–49), then 7–26 and 27–42.
        assertEquals(listOf(0L, 1_288_000L, 208_000L, 808_000L), rec.calls.map { it.first })
        assertEquals(listOf(AsrQuality.FAST, AsrQuality.FAST, AsrQuality.BEST, AsrQuality.BEST), rec.qualities)
        assertEquals(listOf(0, 210), seen.take(2)) // HEAD's passes: spots alone, then the head's words
        assertEquals(expected, sem.load(EP).words.map { it.text })
    }

    /** S5-44: no waiting for the sound analysis; once it is done, the likely ads are next. */
    @Test
    fun theHeadIsRecognisedWhileTheSoundAnalysisRunsAndNotAgain() = runTest {
        val rec = Recognizer()
        val heard = CompletableDeferred<Unit>()
        val acoustic = object : PipelineStage {
            override val id = StageId.ACOUSTIC
            override val version = 1

            override suspend fun inputHash(ctx: StageContext) = "h"

            override suspend fun run(ctx: StageContext, inputHash: String) {
                heard.await()
                ctx.sem.saveStage(ctx.episodeId, ctx.stageRecord("x", version, inputHash))
            }
        }
        val source = PublisherTranscriptSource { SourceInput(null, DURATION_MS, language = "en") }
        val router = DefaultCapabilityRouter(AiProviders(asr = listOf(rec)))
        val listening = AsrStage(router, pcm, source) {
            if (rec.calls.size == 1) heard.complete(Unit) // asked before each session: the second one is starting
            AsrQuality.BEST
        }
        val stages = listOf(SourceStage(source), acoustic, listening)
        assertIs<PipelineOutcome.Done>(PipelineRunner(stages, sem, chunks) { 1L }.run(EP))

        assertEquals(listOf(0L, 148_000L, 298_000L), rec.calls.take(3).map { it.first })
        assertEquals(expected, sem.load(EP).words.map { it.text })
    }

    @Test
    fun aRecognizerErrorPausesAndTheNextRunResumesAtTheFirstMissingWindow() = runTest {
        // The second session dies after 4 segments (40 s): windows 20 and part of 21 are heard, only 20 is complete.
        val flaky = Recognizer(failAfterSegments = 4)
        val paused = run(flaky)
        assertIs<PipelineOutcome.Paused>(paused)
        assertEquals(AsrStage.BUSY, paused.reason)
        assertEquals(21, chunks.puts)

        val rec = Recognizer()
        assertIs<PipelineOutcome.Done>(run(rec))
        assertEquals(listOf(628_000L, 1_228_000L), rec.calls.map { it.first }) // windows 21–40, then 41–49
        assertEquals(expected, sem.load(EP).words.map { it.text })
    }

    @Test
    fun aSessionThatReturnsNothingForAudibleAudioIsRetriedNotStoredAsSilence() = runTest {
        audible = true
        val paused = run(Recognizer(deadOnCall = 2)) // the second 10-minute session dies quietly
        assertIs<PipelineOutcome.Paused>(paused)
        assertEquals(AsrStage.SILENT, paused.reason)
        assertIs<PipelineOutcome.Done>(run(Recognizer()))
        assertEquals(expected, sem.load(EP).words.map { it.text })
    }

    /** S5-51: a lost stretch, here 903 to 951 s, is heard once more, with the windows around it only. */
    @Test
    fun aStretchLostWithoutAnErrorIsRecognisedAgain() = runTest {
        audible = true
        val rec = Recognizer(lost = 903_000L until 951_000L)
        assertIs<PipelineOutcome.Done>(run(rec))
        assertEquals(listOf(0L, 598_000L, 1_198_000L, 898_000L), rec.calls.map { it.first })
        assertEquals(962_000L, rec.calls.last().second) // windows 30 and 31
        assertEquals(expected, sem.load(EP).words.map { it.text })
    }

    @Test
    fun aShortMusicBedIsHeardOnceMoreAndKeepsItsNeighbours() = runTest {
        audible = true
        val music = 903_000L until 951_000L
        val rec = Recognizer(mute = music)
        assertIs<PipelineOutcome.Done>(run(rec))
        assertEquals(4, rec.calls.size)
        assertEquals(expected.filter { it.drop(1).toLong() !in music }, sem.load(EP).words.map { it.text })
    }

    @Test
    fun silenceIsNoHole() = runTest {
        val rec = Recognizer(mute = 903_000L until 951_000L)
        assertIs<PipelineOutcome.Done>(run(rec))
        assertEquals(3, rec.calls.size)
    }

    /** Inside a session, words after the gap show the recognizer was alive: no words there is accepted at once. */
    @Test
    fun aMusicBedInsideASessionIsAcceptedAtOnce() = runTest {
        audible = true
        val music = 300_000L until 420_000L
        assertIs<PipelineOutcome.Done>(run(Recognizer(mute = music)))
        assertEquals(expected.filter { it.drop(1).toLong() !in music }, sem.load(EP).words.map { it.text })
    }

    /** At a session's end (windows 16–19) nothing shows that: recognised once more, then accepted. */
    @Test
    fun aMusicBedAtASessionsEndIsAcceptedOnTheSecondTry() = runTest {
        audible = true
        val music = 480_000L until 600_000L
        assertIs<PipelineOutcome.Paused>(run(Recognizer(mute = music)))
        assertIs<PipelineOutcome.Done>(run(Recognizer(mute = music)))
        assertEquals(expected.filter { it.drop(1).toLong() !in music }, sem.load(EP).words.map { it.text })
    }

    @Test
    fun withoutARecognizerForTheLanguageTheStageSkipsAndRunsWhenOneArrives() = runTest {
        assertIs<PipelineOutcome.Done>(run(Recognizer(lang = "de")))
        assertEquals("skip:no recognizer", sem.stages(EP).getValue("asr").modelId)
        assertIs<PipelineOutcome.Done>(run(Recognizer(lang = "en")))
        assertEquals("rec", sem.stages(EP).getValue("asr").modelId)
    }

    @Test
    fun sessionsSplitAtGapsAndAtTheLimit() {
        val windows = AsrWindows.plan(10 * AsrWindows.WINDOW_MS, speech = null).filter { it.idx != 3 }
        assertEquals(
            listOf(listOf(0, 1), listOf(2), listOf(4, 5), listOf(6, 7), listOf(8, 9)),
            AsrWindows.sessions(windows, 2).map { s ->
                s.map { it.idx }
            },
        )
    }

    private companion object {
        const val EP = 3L
        const val DURATION_MS = 1_500_000L // 25 min
        const val WORD_MS = 1_000L
        const val SEGMENT_WORDS = 10
    }
}
