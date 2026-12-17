/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.acoustic.Acoustics
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.SemWord

/**
 * "First investigation" regions (S3-01h, ADR-019): where ads probably are, transcribed before the rest so the
 * skipper has them early. Acoustic blocks and remembered spots, [PAD_MS] either side (a break's first and last
 * words lie just outside the music bed), and the first and last [EDGE_MS] (pre- and post-rolls, which often have no
 * bed).
 */
object AdRegions {
    const val PAD_MS = 20_000L
    const val EDGE_MS = 180_000L

    fun of(acoustics: Acoustics?, spots: List<SpotHit>, durationMs: Long): List<TimeRange> {
        val found = acoustics?.let(AdAcoustics::blocks).orEmpty() + spots.map { TimeRange(it.startMs, it.endMs) }
        val all = found.map { TimeRange(maxOf(0, it.startMs - PAD_MS), minOf(durationMs, it.endMs + PAD_MS)) } +
            TimeRange(0, minOf(durationMs, EDGE_MS)) + TimeRange(maxOf(0, durationMs - EDGE_MS), durationMs)
        return merge(all)
    }

    /** How far a region grows past an edge an early ad reaches, per round ([grow]). */
    const val STEP_MS = 60_000L

    /** An ad this close to a region's edge may continue beyond it. */
    const val EDGE_TOL_MS = 20_000L

    /**
     * Where to listen next (2026-12-07, Kettle 23994: the early pass missed the first 54 s of a break that began
     * before its region): [STEP_MS] beyond each edge of the [covered] audio that an early ad reaches, except at the
     * episode's ends.
     */
    fun grow(ads: List<AdSegment>, covered: List<TimeRange>, durationMs: Long): List<TimeRange> {
        val out = mutableListOf<TimeRange>()
        merge(covered).forEach { r ->
            val inside = ads.filter { it.endMs > r.startMs && it.startMs < r.endMs }
            if (r.startMs > 0 && inside.any { it.startMs <= r.startMs + EDGE_TOL_MS }) {
                out += TimeRange(maxOf(0, r.startMs - STEP_MS), r.startMs)
            }
            if (r.endMs < durationMs && inside.any { it.endMs >= r.endMs - EDGE_TOL_MS }) {
                out += TimeRange(r.endMs, minOf(durationMs, r.endMs + STEP_MS))
            }
        }
        return merge(out)
    }

    /** Overlapping or touching ranges joined, in time order. */
    fun merge(ranges: List<TimeRange>): List<TimeRange> =
        ranges.sortedBy { it.startMs }.fold(mutableListOf()) { out, r ->
            val last = out.lastOrNull()
            if (last != null && r.startMs <= last.endMs) {
                out[out.lastIndex] = TimeRange(last.startMs, maxOf(last.endMs, r.endMs))
            } else {
                out += r
            }
            out
        }

    /** The regions of this episode from what ACOUSTIC and SPOTS stored. */
    suspend fun of(ctx: StageContext, durationMs: Long): List<TimeRange> = of(
        Acoustics.decode(ctx.sem.artifact(ctx.episodeId, Acoustics.ARTIFACT_KEY)),
        SpotPrints.decodeHits(ctx.sem.artifact(ctx.episodeId, SpotPrints.HITS_KEY)),
        durationMs,
    )
}

/** Ads from the words recognised so far ([AdStage.early]); ASR calls it after the ad regions. Returns the ads. */
fun interface EarlyAds {
    suspend fun run(ctx: StageContext, words: List<SemWord>): List<AdSegment>
}
