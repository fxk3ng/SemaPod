/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sync

import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import app.semapod.sema.core.sem.SemWord
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.math.pow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Simulated episodes: a publisher transcript with noisy timestamps, a file with ads spliced in at sentence pauses,
 * and a recognizer with ML Kit-like errors (ADR-002: ~16 % WER). Truth is known exactly, so edges are checked
 * to the tolerance the player needs.
 */
class InsertionFinderTest {
    /** A spliced-in ad: at [cleanMs] on the publisher timeline, [durationMs] long. */
    private data class Ad(val cleanMs: Long, val durationMs: Long)

    private class Episode(minutes: Int, seed: Int = 1) {
        val words: List<SemWord>
        val vocab = List(VOCAB) { i -> "w${i}x" }

        init {
            val r = Random(seed)
            var t = 0L
            words = buildList {
                var n = 0
                while (t < minutes * 60_000L) {
                    add(SemWord(vocab[zipf(r)], t, t + WORD_MS, 1f))
                    t += WORD_MS + r.nextLong(50, 150) + if (++n % SENTENCE == 0) SENTENCE_PAUSE_MS else 0
                }
            }
        }

        val durationMs get() = words.last().endMs + 2_000

        /** A sentence pause near [ms]: where hosts' ad markers sit. */
        fun pauseNear(ms: Long): Long = words.windowed(2).filter { (a, b) -> b.startMs - a.endMs >= SENTENCE_PAUSE_MS }
            .minBy { (a, _) -> abs(a.endMs - ms) }[0].endMs + 200

        /** Ads speak the same language: same word distribution, unrelated text. */
        fun adWord(r: Random): String = vocab[zipf(r)]

        private fun zipf(r: Random): Int = ((VOCAB.toDouble().pow(r.nextDouble()) - 1)).toInt().coerceIn(0, VOCAB - 1)
    }

    private class Truth(val ep: Episode, ads: List<Ad>, val publisherShiftMs: Long = 0) {
        val ads = ads.sortedBy { it.cleanMs }

        fun toAudio(c: Long) = c + ads.filter { it.cleanMs <= c }.sumOf { it.durationMs }
        fun adRanges() = ads.map { toAudio(it.cleanMs) - it.durationMs to toAudio(it.cleanMs) }
        val audioMs get() = toAudio(ep.durationMs)

        /** What the publisher's file says: cue-wise timestamp errors (interpolated timing) and a constant shift. */
        fun publisherWords(seed: Int = 7): List<SemWord> {
            val r = Random(seed)
            val cues = ep.words.chunked(CUE)
            val err = List(cues.size + 1) { r.nextLong(-PUBLISHER_ERR_MS, PUBLISHER_ERR_MS) - publisherShiftMs }
            // Words interpolated inside cues: the error drifts continuously from one cue to the next, so times stay
            // in order, as in a real VTT/SRT whose word times were spread over each cue.
            return cues.flatMapIndexed { c, cue ->
                cue.mapIndexed { k, w ->
                    val e = err[c] + (err[c + 1] - err[c]) * k / cue.size
                    w.copy(startMs = (w.startMs + e).coerceAtLeast(0), endMs = (w.endMs + e).coerceAtLeast(0))
                }
            }
        }

        var calls = 0

        /** The recognizer: true words in range (dropped, substituted, jittered) plus the ads' speech. */
        fun recognize(range: TimeRange): List<Word> {
            calls++
            val r = Random(range.startMs.toInt())
            val content = ep.words.mapNotNull { w ->
                val a = toAudio(w.startMs)
                val text = when {
                    r.nextDouble() < DROP -> null
                    r.nextDouble() < SUBSTITUTE -> "noise${r.nextInt(50)}"
                    else -> w.text
                }
                if (text != null && a >= range.startMs && a < range.endMs) text to a else null
            }
            val ad = adRanges().flatMap { (s, e) ->
                (s until e step AD_WORD_MS).filter {
                    it >= range.startMs && it < range.endMs
                }.map { ep.adWord(r) to it }
            }
            return (content + ad).sortedBy { it.second }.map { (t, a) ->
                val s = (a + r.nextLong(-80, 80)).coerceAtLeast(0)
                Word(t, s, s + 300, 0.9f)
            }
        }
    }

    private suspend fun find(t: Truth, feed: Boolean = true) = InsertionFinder(
        TranscriptIndex(t.publisherWords()),
        audioMs = t.audioMs,
        publisherMs = if (feed) t.ep.durationMs else null,
        transcriptEndMs = t.ep.words.last().endMs,
        probe = t::recognize,
    ).find()

    /** Signed edge errors per ad: positive = content skipped, negative = ad left playing. */
    private data class EdgeError(val start: Long, val end: Long, val converged: Boolean)

    private fun edgeErrors(t: Truth, map: SyncMap): List<EdgeError> {
        val truth = t.adRanges()
        assertEquals(truth.size, map.ads.size, "ads found: ${map.ads}")
        return truth.zip(map.ads) { want, got ->
            EdgeError(want.first - got.adStartMs, got.adEndMs - want.second, got.converged)
        }
    }

    /**
     * The player's spec, asymmetric on purpose: skipping content is worse than hearing a little ad. Content cut
     * ≤ [CUT_OK_MS] (the edge pad absorbs a misheard first or last word), ad left ≤ [LEFTOVER_OK_MS].
     */
    private fun assertEdges(t: Truth, map: SyncMap) {
        edgeErrors(t, map).forEach { e ->
            assertTrue(e.start in -LEFTOVER_OK_MS..CUT_OK_MS && e.end in -LEFTOVER_OK_MS..CUT_OK_MS, "$e in ${map.ads}")
            assertTrue(e.converged, "$e")
        }
        assertWordTimes(t, map)
    }

    /** Publisher times land within the publisher's own timestamp error of the true file time. */
    private fun assertWordTimes(t: Truth, map: SyncMap) {
        val pub = t.publisherWords()
        t.ep.words.indices.step(97).forEach { i ->
            val err = map.toAudio(pub[i].startMs) - t.toAudio(t.ep.words[i].startMs)
            assertTrue(abs(err) <= 2 * PUBLISHER_ERR_MS, "word $i off by $err ms")
        }
    }

    @Test
    fun aCleanEpisodeHasNoInsertionsAndCostsAFewProbes() = runTest {
        val t = Truth(Episode(60), emptyList())
        val map = find(t)
        assertTrue(map.insertions.isEmpty(), "${map.insertions}")
        assertTrue(abs(map.baseOffsetMs) <= PUBLISHER_ERR_MS)
        // 60 min: both ends, and one point at least every 10 min between them (30 probes before S5-43).
        assertTrue(t.calls <= 10, "${t.calls} probes")
    }

    @Test
    fun preRollAndMidRollsAreFoundToTheWord() = runTest {
        val ep = Episode(60)
        val t =
            Truth(
                ep,
                listOf(Ad(0, 30_000), Ad(ep.pauseNear(20 * 60_000L), 60_000), Ad(ep.pauseNear(41 * 60_000L), 45_000)),
            )
        val map = find(t)
        assertEdges(t, map)
        assertEquals(0, map.ads.first().adStartMs, "a pre-roll is skipped from the very start")
        assertTrue(map.probedMs <= t.audioMs * 0.25, "probed ${map.probedMs} of ${t.audioMs}")
    }

    @Test
    fun twoBreaksWithinOneCoarseStepAreSeparated() = runTest {
        val ep = Episode(30, seed = 3)
        val t =
            Truth(ep, listOf(Ad(ep.pauseNear(10 * 60_000L), 30_000), Ad(ep.pauseNear(10 * 60_000L + 50_000), 40_000)))
        assertEdges(t, find(t))
    }

    @Test
    fun randomEpisodesAcrossSeeds() = runTest {
        val all = mutableListOf<EdgeError>()
        var probed = 0L
        var audio = 0L
        for (seed in 1..SWEEP) {
            val r = Random(seed * 31)
            val ep = Episode(r.nextInt(25, 90), seed = seed)
            val count = r.nextInt(0, 4)
            val spots = List(count) { ep.pauseNear(r.nextLong(3 * 60_000L, ep.durationMs - 3 * 60_000L)) }.distinct()
                .sorted().fold(listOf<Long>()) { acc, x ->
                    if (acc.isEmpty() ||
                        x - acc.last() > 20_000
                    ) {
                        acc + x
                    } else {
                        acc
                    }
                }
            val pre = if (r.nextBoolean()) listOf(Ad(0, r.nextLong(15_000, 90_000))) else emptyList()
            val t = Truth(ep, pre + spots.map { Ad(it, r.nextLong(15_000, 120_000)) })
            val map = find(t)
            val errors = runCatching { edgeErrors(t, map).also { assertWordTimes(t, map) } }
                .getOrElse { throw AssertionError("seed $seed, ads ${t.ads}: ${it.message}") }
            errors.forEach { e -> assertTrue(maxOf(e.start, e.end) <= CUT_OK_MS, "seed $seed cuts content: $e") }
            all += errors
            probed += map.probedMs
            audio += t.audioMs
        }
        // Measured (ADR-015): ~96 % converge; their edges leave ~0.8 s of ad (median), ≤ 2.5 s at p95.
        val converged = all.filter { it.converged }
        assertTrue(converged.size >= all.size * 0.9, "converged ${converged.size} of ${all.size}")
        val tight = converged.count { minOf(it.start, it.end) >= -LEFTOVER_OK_MS }
        assertTrue(tight >= converged.size * 0.9, "tight $tight of ${converged.size}")
        assertTrue(probed <= audio * 0.12, "probed $probed of $audio")
    }

    @Test
    fun aPostRollIsTheAudioPastThePublishersLength() = runTest {
        val ep = Episode(20, seed = 5)
        val t = Truth(ep, listOf(Ad(ep.durationMs, 40_000)))
        val map = find(t)
        assertEquals(1, map.ads.size)
        // Never before the last word; the feed duration includes the trailing silence.
        assertTrue(map.ads.single().adStartMs in ep.words.last().endMs..ep.durationMs + LEFTOVER_OK_MS, "${map.ads}")
        assertEquals(t.audioMs, map.ads.single().adEndMs)
    }

    @Test
    fun aTooShortFeedDurationNeverCutsTheEnding() = runTest {
        val ep = Episode(20, seed = 6)
        val t = Truth(ep, emptyList())
        val map = InsertionFinder(
            TranscriptIndex(t.publisherWords()),
            audioMs = t.audioMs,
            publisherMs = ep.durationMs - 5 * 60_000, // the feed claims 5 minutes less
            transcriptEndMs = ep.words.last().endMs,
            probe = t::recognize,
        ).find()
        assertTrue(map.ads.all { it.adStartMs >= ep.words.last().endMs - PUBLISHER_ERR_MS }, "${map.ads}")
    }

    @Test
    fun aConstantPublisherShiftIsCorrectedWithoutInventingAds() = runTest {
        val t = Truth(Episode(20, seed = 9), emptyList(), publisherShiftMs = 3_000)
        val map = find(t)
        assertTrue(map.ads.isEmpty())
        assertTrue(abs(map.baseOffsetMs - 3_000) <= PUBLISHER_ERR_MS, "base ${map.baseOffsetMs}")
    }

    @Test
    fun nothingRecognizableLeavesTheTimesAlone() = runTest {
        val t = Truth(Episode(10), emptyList())
        val map = InsertionFinder(
            TranscriptIndex(t.publisherWords()),
            t.audioMs,
            t.ep.durationMs,
            t.ep.words.last().endMs,
        ) { r ->
            listOf(Word("static", r.startMs, r.startMs + 100, 0.1f))
        }.find()
        assertEquals(SyncMap.IDENTITY.copy(probedMs = map.probedMs), map)
    }

    @Test
    fun theMapSurvivesItsCodec() {
        val map =
            SyncMap(
                1_200,
                listOf(Insertion(0, 300, 30_000, 30_000, true), Insertion(600_000, 630_000, 690_000, 60_000, false)),
                99,
            )
        assertEquals(map, SyncMap.decode(map.encode()))
        assertEquals(null, SyncMap.decode("{broken"))
        assertEquals(31_200L, map.toAudio(0)) // base 1.2 s + the 30 s pre-roll
        assertEquals(599_999L + 31_200, map.toAudio(599_999))
        assertEquals(600_000L + 91_200, map.toAudio(600_000)) // after the 60 s mid-roll
        assertEquals(1, map.ads.size.coerceAtMost(1)) // both have positive shifts and ranges
        assertEquals(2, map.ads.size)
    }

    private companion object {
        const val VOCAB = 1_500
        const val WORD_MS = 300L
        const val SENTENCE = 12
        const val SENTENCE_PAUSE_MS = 700L
        const val CUE = 10
        const val PUBLISHER_ERR_MS = 1_500L
        const val DROP = 0.15
        const val SUBSTITUTE = 0.08
        const val CUT_OK_MS = 1_000L
        const val LEFTOVER_OK_MS = 3_500L
        const val SWEEP = 40
        const val AD_WORD_MS = 400L
    }
}
