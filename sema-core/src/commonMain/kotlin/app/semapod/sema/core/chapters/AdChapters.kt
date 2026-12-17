/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.chapters

import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.text.Lexicons

/**
 * Ads are not content (S5-12b): a host read is still a sales pitch, not what the show is about. Kettle's chapters
 * were titled after the products and its summary praised them. The ADS stage's segments, of every type, decide:
 *
 * - CHAPTERS: an ad block is a chapter of its own, from its first to its last utterance. Topic boundaries inside
 *   it are dropped, so an ad neither splits a topic nor hides in one.
 * - SUMMARIES: utterances in ads never reach the model; a chapter that is mostly ad gets a fixed label
 *   ("Werbung: Shopify") instead of a generated title and summary.
 */
class AdChapters(ads: List<AdSegment>) {
    /** Ads closer than [JOIN_GAP_MS] are one break. */
    private val blocks: List<LongRange> = ads.sortedBy { it.startMs }.fold(mutableListOf<LongRange>()) { acc, a ->
        val last = acc.lastOrNull()
        if (last != null && a.startMs - last.last <= JOIN_GAP_MS) {
            acc[acc.lastIndex] = last.first..maxOf(last.last, a.endMs)
        } else {
            acc += a.startMs..a.endMs
        }
        acc
    }
    private val sponsors = ads.filter { it.sponsor != null }

    val none: Boolean get() = blocks.isEmpty()

    /** An utterance is ad when its middle lies in an ad break. */
    fun isAd(u: Utterance): Boolean = ((u.startMs + u.endMs) / 2).let { mid -> blocks.any { mid in it } }

    /**
     * [topicStarts] (from 0, sorted) with the ad breaks as chapters of their own: boundaries inside a break go, and
     * each break starts a chapter at its first utterance and ends at the first utterance after it.
     */
    fun starts(topicStarts: List<Long>, utterances: List<Utterance>): List<Long> {
        if (none || utterances.isEmpty()) return topicStarts
        val ad = utterances.map(::isAd)
        val edges = mutableListOf<Long>()
        for (i in utterances.indices) {
            val enters = ad[i] && (i == 0 || !ad[i - 1])
            val leaves = !ad[i] && i > 0 && ad[i - 1]
            if (enters || leaves) edges += utterances[i].startMs
        }
        val inside = { t: Long -> utterances.indexOfFirst { it.startMs >= t }.let { i -> i >= 0 && ad[i] } }
        val kept = topicStarts.filter { t ->
            t == 0L || (!inside(t) && edges.none { kotlin.math.abs(it - t) < NEAR_MS })
        }
        return (kept + edges).filter { it >= 0 }.distinct().sorted()
    }

    /** Share of the speech in [utterances] that is ad, by duration. */
    fun share(utterances: List<Utterance>): Double {
        val total = utterances.sumOf { it.endMs - it.startMs }
        if (total <= 0) return 0.0
        return utterances.filter(::isAd).sumOf { it.endMs - it.startMs }.toDouble() / total
    }

    /** Whether a stored chapter over [startMs, endMs) is an ad break, by time (S4-08). */
    fun covers(startMs: Long, endMs: Long): Boolean {
        val inside = blocks.sumOf { (minOf(it.last, endMs) - maxOf(it.first, startMs)).coerceAtLeast(0) }
        return endMs > startMs && inside >= (endMs - startMs) * AD_CHAPTER_SHARE
    }

    /** The label of an ad chapter over [startMs, endMs): "Werbung", or "Werbung: Shopify, Squarespace". */
    fun label(startMs: Long, endMs: Long, lang: LanguageTag): String {
        val names = sponsors.filter { it.startMs < endMs && it.endMs > startMs }
            .mapNotNull { it.sponsor?.trim()?.takeIf(String::isNotEmpty) }.distinct().take(MAX_SPONSORS)
        val word = WORDS[lang.language] ?: Lexicons.of(lang)?.ad ?: WORDS.getValue("en")
        return if (names.isEmpty()) word else "$word: ${names.joinToString(", ")}"
    }

    companion object {
        /** A chapter at least this much ad (by speech time) is an ad chapter. */
        const val AD_CHAPTER_SHARE = 0.6
        private const val JOIN_GAP_MS = 20_000L

        /** A topic boundary this close to an ad edge is the same cut. */
        private const val NEAR_MS = 15_000L
        private const val MAX_SPONSORS = 3

        private val WORDS = mapOf("en" to "Ad", "de" to "Werbung")
    }
}
