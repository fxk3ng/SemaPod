/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.sem.AdSegment
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * S3-01m: how well the ad skipper does against hand-labelled ads, in the terms of PLAN S3-01 (recall ≥ 0.9, false
 * skips < 2 % of non-ad time).
 *
 * - **Skipped** is what the player would jump over by default ([skipped]): detected ads with confidence ≥
 *   [AdFusion.SKIP], plus the publisher's sponsor chapters. Mirrors `AdRules` in the app with full access and no
 *   "support the creator".
 * - **Found:** a labelled ad of which at least [FOUND_COVERAGE] is skipped. **Recall** counts ads, as the plan does;
 *   [AdScore.timeRecall] counts milliseconds.
 * - **False skips:** skipped milliseconds outside every labelled ad, over all non-ad milliseconds.
 * - **Edges** of a found ad, signed, from the skipped stretch that covers most of it: start error > 0 and end error
 *   < 0 mean ad audio is heard; start error < 0 and end error > 0 mean content is cut.
 */
object AdScoring {
    const val FOUND_COVERAGE = 0.8

    data class Span(val startMs: Long, val endMs: Long) {
        val lengthMs: Long get() = endMs - startMs
    }

    /** One labelled ad and what the skipper did with it. */
    data class Hit(val truth: Span, val skippedMs: Long, val startErrorMs: Long?, val endErrorMs: Long?) {
        val found: Boolean get() = startErrorMs != null
    }

    /** What the player skips by default: confident detections and sponsor chapters, merged. */
    fun skipped(
        ads: List<AdSegment>,
        sponsorChapters: List<SponsorChapters.Span> = emptyList(),
        threshold: Float = AdFusion.SKIP,
    ): List<Span> = merge(
        ads.filter { it.confidence >= threshold }.map { Span(it.startMs, it.endMs) } +
            sponsorChapters.map { Span(it.startMs, it.endMs) },
    )

    fun score(truth: List<Span>, skipped: List<Span>, durationMs: Long): AdScore {
        val ads = merge(truth)
        val skips = merge(skipped)
        val hits = ads.map { ad -> hit(ad, skips) }
        val adMs = ads.sumOf { it.lengthMs }
        val skippedTotal = skips.sumOf { overlap(it, Span(0, durationMs)) }
        val skippedAdMs = hits.sumOf { it.skippedMs }
        return AdScore(
            hits = hits,
            adMs = adMs,
            nonAdMs = max(0, durationMs - adMs),
            skippedAdMs = skippedAdMs,
            falseSkipMs = max(0, skippedTotal - skippedAdMs),
        )
    }

    /** Several episodes as one: their ads, ad time and non-ad time pooled. */
    fun pool(scores: List<AdScore>): AdScore = AdScore(
        hits = scores.flatMap { it.hits },
        adMs = scores.sumOf { it.adMs },
        nonAdMs = scores.sumOf { it.nonAdMs },
        skippedAdMs = scores.sumOf { it.skippedAdMs },
        falseSkipMs = scores.sumOf { it.falseSkipMs },
    )

    private fun hit(ad: Span, skips: List<Span>): Hit {
        val covered = skips.sumOf { overlap(it, ad) }
        if (covered < FOUND_COVERAGE * ad.lengthMs) return Hit(ad, covered, null, null)
        val main = skips.maxBy { overlap(it, ad) }
        return Hit(ad, covered, main.startMs - ad.startMs, main.endMs - ad.endMs)
    }

    private fun overlap(a: Span, b: Span): Long = max(0, min(a.endMs, b.endMs) - max(a.startMs, b.startMs))

    /** Sorted, with touching or overlapping spans joined; empty spans dropped. */
    fun merge(spans: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        for (s in spans.filter { it.endMs > it.startMs }.sortedBy { it.startMs }) {
            val last = out.lastOrNull()
            if (last != null && s.startMs <= last.endMs) {
                out[out.lastIndex] = Span(last.startMs, max(last.endMs, s.endMs))
            } else {
                out += s
            }
        }
        return out
    }
}

/** [AdScoring.score]'s result for one episode, or several pooled. */
data class AdScore(
    val hits: List<AdScoring.Hit>,
    val adMs: Long,
    val nonAdMs: Long,
    val skippedAdMs: Long,
    val falseSkipMs: Long,
) {
    val found: Int get() = hits.count { it.found }

    /** Labelled ads found, over all labelled ads; 1 when there are none. */
    val recall: Double get() = if (hits.isEmpty()) 1.0 else found.toDouble() / hits.size

    val timeRecall: Double get() = if (adMs == 0L) 1.0 else skippedAdMs.toDouble() / adMs

    val falseSkipRate: Double get() = if (nonAdMs == 0L) 0.0 else falseSkipMs.toDouble() / nonAdMs

    /** Median |error| of the found ads' starts and ends, null when nothing was found. */
    val medianEdgeErrorMs: Long?
        get() = hits.filter { it.found }
            .flatMap { listOfNotNull(it.startErrorMs, it.endErrorMs).map(::abs) }
            .sorted()
            .let { if (it.isEmpty()) null else it[it.size / 2] }

    /** PLAN S3-01's targets. */
    val meetsTargets: Boolean get() = recall >= TARGET_RECALL && falseSkipRate < TARGET_FALSE_SKIP

    companion object {
        const val TARGET_RECALL = 0.9
        const val TARGET_FALSE_SKIP = 0.02
    }
}
