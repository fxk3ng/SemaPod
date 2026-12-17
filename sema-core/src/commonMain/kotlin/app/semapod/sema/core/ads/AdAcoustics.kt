/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.acoustic.Acoustics
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import kotlin.math.abs

/**
 * Signal (b) of S3-01 (ADR-019): produced spots in the sound. Measured on Kettle 23991 (2026-12-07):
 * - **music bed**: music while someone speaks, averaged over [SMOOTH_MS]: ads 0.29, show 0.02 (show 95th
 *   percentile 0.02, ads 25th percentile 0.09), so regions above [BED_ON] are spot candidates;
 * - **markers** between spots and around breaks: splice silences ([SPLICE_MS] or more, 1.0–3.5 s seen) and music
 *   stings (music ≥ [STING_MUSIC], speech < [STING_SPEECH] for [STING_MS]). A bed region is cut at its markers into
 *   blocks, and block edges move to the nearest marker within [SNAP_MS], which undoes the smoothing's blur.
 *
 * A bed alone is not an ad: a cold open or intro over theme music has one too. [apply] uses a block only with the
 * transcript's word for it: an ad found there (which then grows to the block) or an ad cue in the block's lines.
 */
object AdAcoustics {
    const val VOICED = 0.3f
    const val BED_ON = 0.08f
    const val SMOOTH_MS = 10_000L
    const val MIN_VOICED_FRAMES = 4
    const val SPLICE_MS = 1_000L
    const val STING_MUSIC = 0.6f
    const val STING_SPEECH = 0.1f
    const val STING_MS = 900L
    const val SNAP_MS = 6_000L
    const val BLUR_MS = 2_000L

    /** Spots run 15 s or more; Kettle's theme-music intro made an 8 s block. */
    const val MIN_BLOCK_MS = 12_000L
    const val MAX_BLOCK_MS = 240_000L
    const val OVERLAP_SHARE = 0.5

    /** A block the transcript confirms adds this; a block with only cues starts at [CUED_BASE]. */
    const val BED = 0.1f
    const val CUED_BASE = 0.6f
    const val SIGNAL = "acoustic"

    /** Splices and stings, sorted by start. */
    fun markers(a: Acoustics): List<TimeRange> {
        val splices = a.silences.filter { it.endMs - it.startMs >= SPLICE_MS }
        val stings = mutableListOf<TimeRange>()
        var first = -1
        for (i in 0..a.size) {
            val sting = i < a.size && a.music[i] >= STING_MUSIC && a.speech[i] < STING_SPEECH
            if (sting && first < 0) first = i
            if (!sting && first >= 0) {
                val r = TimeRange(a.centerMs(first) - a.hopMs / 2, a.centerMs(i - 1) + a.hopMs / 2)
                if (r.endMs - r.startMs >= STING_MS) stings += r
                first = -1
            }
        }
        return (splices + stings).sortedBy { it.startMs }
    }

    /** Bed regions cut at markers, edges snapped to markers; [MIN_BLOCK_MS]..[MAX_BLOCK_MS] long. */
    fun blocks(a: Acoustics): List<TimeRange> {
        val marks = markers(a)
        return bedRegions(a).flatMap { region -> cut(region, marks) }
            .map { snap(it, marks, a.size * a.hopMs + a.frameMs) }
            .filter { it.endMs - it.startMs in MIN_BLOCK_MS..MAX_BLOCK_MS }
    }

    /** Frames whose smoothed music-under-speech level exceeds [BED_ON], as time ranges. */
    fun bedRegions(a: Acoustics): List<TimeRange> {
        val half = (SMOOTH_MS / a.hopMs / 2).toInt()
        val on = BooleanArray(a.size) { i ->
            var bed = 0f
            var voiced = 0
            for (k in maxOf(0, i - half)..minOf(a.size - 1, i + half)) {
                if (a.speech[k] > VOICED) {
                    bed += a.music[k]
                    voiced++
                }
            }
            voiced >= MIN_VOICED_FRAMES && bed / voiced > BED_ON
        }
        val out = mutableListOf<TimeRange>()
        var first = -1
        for (i in 0..a.size) {
            val v = i < a.size && on[i]
            if (v && first < 0) first = i
            if (!v && first >= 0) {
                out += TimeRange(maxOf(0, a.centerMs(first) - a.hopMs / 2), a.centerMs(i - 1) + a.hopMs / 2)
                first = -1
            }
        }
        return out
    }

    private fun cut(region: TimeRange, marks: List<TimeRange>): List<TimeRange> {
        val out = mutableListOf<TimeRange>()
        var start = region.startMs
        marks.filter { it.startMs > region.startMs && it.endMs < region.endMs }.forEach { m ->
            if (m.startMs > start) out += TimeRange(start, m.startMs)
            start = maxOf(start, m.endMs)
        }
        if (region.endMs > start) out += TimeRange(start, region.endMs)
        return out
    }

    /**
     * Each edge moves to the nearest marker within [SNAP_MS]. An edge without one is the smoothing's blur: the
     * smoothed level crosses [BED_ON] before the bed starts (about 2.4 s for a 0.4 bed), so it moves in by
     * [BLUR_MS], except at the episode's start and end.
     */
    private fun snap(b: TimeRange, marks: List<TimeRange>, endMs: Long): TimeRange {
        val start = marks.map { it.endMs }.filter { abs(it - b.startMs) <= SNAP_MS }
            .minByOrNull { abs(it - b.startMs) } ?: if (b.startMs < BLUR_MS) b.startMs else b.startMs + BLUR_MS
        val end = marks.map { it.startMs }.filter { abs(it - b.endMs) <= SNAP_MS && it > start }
            .minByOrNull { abs(it - b.endMs) } ?: if (b.endMs > endMs - BLUR_MS) b.endMs else b.endMs - BLUR_MS
        return TimeRange(start, maxOf(end, start))
    }

    /**
     * Grows the transcript's [ads] to the blocks they lie in (confidence + [BED], signal [SIGNAL]); blocks no ad
     * touches become ads when [cuesIn] finds an ad cue in them, scored by [score] from [CUED_BASE]. Ads that touch
     * no block are unchanged.
     */
    fun apply(
        ads: List<AdSegment>,
        blocks: List<TimeRange>,
        cuesIn: (Long, Long) -> Set<String>,
        score: (base: Float, cues: Set<String>) -> Float,
    ): List<AdSegment> {
        val grown = ads.map { ad ->
            val touched = blocks.filter { holds(it, ad.startMs, ad.endMs) }
            if (touched.isEmpty()) {
                ad
            } else {
                ad.copy(
                    startMs = minOf(ad.startMs, touched.minOf { it.startMs }),
                    endMs = maxOf(ad.endMs, touched.maxOf { it.endMs }),
                    confidence = score(ad.confidence + BED, emptySet()),
                    signals = ad.signals + SIGNAL,
                )
            }
        }
        val cued = blocks.filter { b -> ads.none { it.startMs < b.endMs && b.startMs < it.endMs } }.mapNotNull { b ->
            val cues = cuesIn(b.startMs, b.endMs)
            cues.takeIf { it.isNotEmpty() }?.let {
                val signals = setOf(SIGNAL) + it.map { c -> "cue:$c" }
                AdSegment(b.startMs, b.endMs, AdType.HOST_READ, null, score(CUED_BASE, it), signals)
            }
        }
        return merge(grown + cued)
    }

    /**
     * The block and the ad share at least [OVERLAP_SHARE] of the shorter one: an ad that only grazes a block (the
     * show's credits over a music bed right after a post-roll) doesn't take it over.
     */
    private fun holds(block: TimeRange, startMs: Long, endMs: Long): Boolean {
        val overlap = minOf(block.endMs, endMs) - maxOf(block.startMs, startMs)
        return overlap > 0 && overlap >= OVERLAP_SHARE * minOf(block.endMs - block.startMs, endMs - startMs)
    }

    /** Overlapping ads become one: the union, both sponsors, the stronger one's confidence and type. */
    fun merge(ads: List<AdSegment>): List<AdSegment> = ads.sortedBy { it.startMs }.fold(mutableListOf()) { out, ad ->
        val prev = out.lastOrNull()
        if (prev != null && ad.startMs < prev.endMs) {
            val strong = if (ad.confidence > prev.confidence) ad else prev
            out[out.lastIndex] = strong.copy(
                startMs = prev.startMs,
                endMs = maxOf(prev.endMs, ad.endMs),
                sponsor = listOfNotNull(prev.sponsor, ad.sponsor).distinct().joinToString(", ").ifEmpty { null },
                signals = prev.signals + ad.signals,
            )
        } else {
            out += ad
        }
        out
    }
}
