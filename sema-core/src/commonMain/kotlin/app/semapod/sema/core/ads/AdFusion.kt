/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.search.TitleMatch
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.text.Scripts
import kotlin.math.roundToInt

/** An ad the classifier found: lines [first]..[last] (inclusive). */
data class LineSpan(val first: Int, val last: Int, val sponsor: String? = null)

/**
 * Fuses the signals into ads with a confidence (S3-01). The player skips from 0.8 (`AdRules`), so:
 * - the classifier alone (0.65) only marks an ad;
 * - the classifier plus a code, a sponsor phrase, a known sponsor or a web address in or next to the passage
 *   (≥ 0.8) skips it;
 * - (d) a read remembered from earlier episodes of the show ([MemoryHit]) starts at [MEMORY_BASE] and rises with
 *   how much of it recurs, up to [MEMORY_BASE] + [MEMORY_SLOPE]; it needs no model, so it works in the background;
 * - classifier and memory on the same passage add [AGREE];
 * - cues without the classifier (0.5) only mark;
 * - a passage longer than [LONG_MS] loses [LONG_PENALTY]: the model may have swallowed content around a read;
 * - words still on the feed's timeline (SYNC didn't run) lose [UNSYNCED_FACTOR]: an inserted ad would shift them.
 * - a disclaimer (small print) adds [OFFER_CUE] like an offer;
 * - ad breaks ([closeBreaks]): ads less than [TOUCH_MS] apart are one break, their edges meet; a gap of up to
 *   [BETWEEN_MS] between two skip-confident ads is a spot of its own (DAI breaks are runs of 30–60 s spots, and a
 *   spot without a sponsor phrase, e.g. a bank's brand ad, gets no span from the model).
 * - one read in pieces ([closeBreaks]): two ads of the same sponsor up to [SAME_SPONSOR_MS] apart are one ad when
 *   one of them skips and the gap names the sponsor again. A host read can drift into an anecdote the model takes
 *   for conversation before it returns to the sponsor and its sign-off (S3-01n: a bank card read on the Pixel lost
 *   its last 85 s that way).
 *
 * Signal (b) of PLAN S3-01, the sound, comes in through [AdAcoustics].
 */
object AdFusion {
    const val LLM_BASE = 0.65f
    const val MEMORY_BASE = 0.7f
    const val MEMORY_SLOPE = 0.15f
    const val AGREE = 0.1f
    const val STRONG_CUE = 0.2f
    const val URL_CUE = 0.15f
    const val OFFER_CUE = 0.1f
    const val POSITION = 0.05f
    const val CUES_ONLY = 0.5f
    const val LONG_MS = 4 * 60_000L
    const val LONG_PENALTY = 0.2f
    const val UNSYNCED_FACTOR = 0.8f
    const val MAX_CONFIDENCE = 0.95f
    const val MIN_MS = 5_000L

    /** The player's skip threshold (`AdRules`). */
    const val SKIP = 0.8f
    const val TOUCH_MS = 20_000L
    const val BETWEEN_MS = 75_000L

    /** A spot between two skipped ads: skipped when it has an ad cue of its own, else marked. */
    const val BETWEEN_CUED = 0.8f
    const val BETWEEN_BARE = 0.7f
    const val BETWEEN = "between_ads"

    /** Pieces of one sponsor's read: how far apart they may be, and the signal on the joined ad. */
    const val SAME_SPONSOR_MS = 3 * 60_000L
    const val SAME_SPONSOR = "same_sponsor"

    /** The first and last [EDGE_SHARE] of an episode are where reads cluster (pre-/post-roll position prior). */
    const val EDGE_SHARE = 0.1

    /** Spans from overlapping windows that touch or overlap become one ad. */
    fun merge(spans: List<LineSpan>): List<LineSpan> = spans.sortedBy { it.first }.fold(mutableListOf()) { out, s ->
        val prev = out.lastOrNull()
        if (prev != null && s.first <= prev.last + 1) {
            out[out.lastIndex] = prev.copy(last = maxOf(prev.last, s.last), sponsor = prev.sponsor ?: s.sponsor)
        } else {
            out += s
        }
        out
    }

    /** Each line's ad cues, with [KNOWN_SPONSOR] where it names one of the show's [sponsors]. */
    fun cues(
        lines: List<TranscriptLine>,
        sponsors: Set<String>,
        show: String?,
        lang: LanguageTag? = null,
    ): List<Set<String>> {
        val known = sponsors.filterNot {
            SelfPromo.isShow(it, show)
        }.map { Regex(NOT_WORD_BEFORE + Regex.escape(TitleMatch.fold(it)) + NOT_WORD_AFTER) }
        return lines.map { l ->
            val folded = TitleMatch.fold(l.text)
            AdCues.of(l.text, lang) + if (known.any { it.containsMatchIn(folded) }) setOf(KNOWN_SPONSOR) else emptySet()
        }
    }

    /**
     * [spans] null means no classifier was available: then lines with a strong cue and another cue become
     * low-confidence marks. [memory] and [sponsors] come from earlier episodes of the show (S3-01 d).
     */
    fun fuse(
        lines: List<TranscriptLine>,
        spans: List<LineSpan>?,
        synced: Boolean,
        memory: List<MemoryHit> = emptyList(),
        sponsors: Set<String> = emptySet(),
        acoustic: List<TimeRange> = emptyList(),
        spots: List<SpotHit> = emptyList(),
        show: String? = null,
        lang: LanguageTag? = null,
    ): List<AdSegment> {
        if (lines.isEmpty()) return spots.map(SpotHit::toAd)
        val cues = cues(lines, sponsors, show, lang)
        val endMs = lines.last().endMs
        val candidates = buildList {
            spans?.let(::merge)?.forEach { add(Candidate(it, LLM_BASE, setOf(LLM))) }
            memory.forEach { add(Candidate(it.span, memoryBase(it.containment), setOf(MEMORY))) }
        }.let { found ->
            // Cue clusters only where neither the model nor memory found a read: their edges are the better ones.
            val clusters = if (spans == null) cueClusters(cues) else emptyList()
            found + clusters.filter { c -> found.none { c.first <= it.span.last && it.span.first <= c.last } }
                .map { Candidate(it, CUES_ONLY, emptySet()) }
        }
        val ads = combine(candidates).mapNotNull { cand ->
            val first = cand.span.first.coerceIn(lines.indices)
            val last = cand.span.last.coerceIn(first, lines.lastIndex)
            val start = lines[first].startMs
            val end = lines[last].endMs
            val near = (maxOf(0, first - 1)..minOf(lines.lastIndex, last + 1)).flatMap { cues[it] }.toSet()
            val atEdge = start < endMs * EDGE_SHARE || end > endMs * (1 - EDGE_SHARE)
            val c = score(cand.base, if (cand.sources.isNotEmpty()) near else emptySet(), atEdge, end - start, synced)
            val signals = buildSet {
                addAll(cand.sources)
                near.forEach { add("cue:$it") }
                if (atEdge) add("position")
            }
            AdSegment(start, end, AdType.HOST_READ, cand.span.sponsor, c, signals)
                .takeIf { end - start >= MIN_MS }
        }
        // (d) Spots heard before (S3-01g): exact edges; an ad they overlap becomes one with them.
        val heard = if (spots.isEmpty()) ads else AdAcoustics.merge(ads + spots.map(SpotHit::toAd))
        // The show promoting itself is marked before the breaks close, so it neither fills nor bridges one.
        return SelfPromo.mark(breaks(SelfPromo.mark(heard, show), lines, cues, acoustic, synced), show)
    }

    /** (b) Acoustic blocks (S3-01f), whose edges are splices, sharper than a line's first or last word; then breaks. */
    private fun breaks(
        ads: List<AdSegment>,
        lines: List<TranscriptLine>,
        cues: List<Set<String>>,
        acoustic: List<TimeRange>,
        synced: Boolean,
    ): List<AdSegment> {
        val cuesIn = { from: Long, to: Long ->
            lines.indices.filter { lines[it].startMs >= from - EDGE_SLACK_MS && lines[it].endMs <= to + EDGE_SLACK_MS }
                .flatMap { cues[it] }.toSet()
        }
        // A grown ad's confidence already carries the unsynced factor; cue-only blocks still need it.
        val withSound = AdAcoustics.apply(ads, acoustic, cuesIn) { base, c ->
            score(base, c, false, 0, synced || c.isEmpty())
        }
        val textIn = { from: Long, to: Long ->
            lines.filter { it.startMs >= from - EDGE_SLACK_MS && it.endMs <= to + EDGE_SLACK_MS }
                .let { l -> Scripts.join(l.map { it.text }) }
        }
        return closeBreaks(withSound, textIn, cuesIn)
    }

    /**
     * Ads of one break become contiguous: a short gap closes (the earlier ad ends where the next starts), and a
     * spot-sized gap between two skipped ads becomes an ad of its own, skipped if [cuesIn] finds an ad cue there.
     * Two pieces of one sponsor's read become one ad when [textIn] (the gap's transcript) names the sponsor.
     */
    fun closeBreaks(
        ads: List<AdSegment>,
        textIn: (Long, Long) -> String = { _, _ -> "" },
        cuesIn: (Long, Long) -> Set<String>,
    ): List<AdSegment> = ads.sortedBy { it.startMs }.fold(mutableListOf()) { out, ad ->
        val prev = out.lastOrNull()
        val gap = prev?.let { ad.startMs - it.endMs } ?: Long.MAX_VALUE
        if (prev != null && gap > 0 && sameRead(prev, ad, gap, textIn)) {
            out[out.lastIndex] = prev.copy(
                endMs = ad.endMs,
                confidence = maxOf(prev.confidence, ad.confidence),
                signals = prev.signals + ad.signals + SAME_SPONSOR,
            )
            return@fold out
        }
        when {
            prev == null || gap <= 0 -> Unit

            gap <= TOUCH_MS -> out[out.lastIndex] = prev.copy(endMs = ad.startMs)

            gap <= BETWEEN_MS && prev.confidence >= SKIP && ad.confidence >= SKIP -> {
                val cues = cuesIn(prev.endMs, ad.startMs)
                out += AdSegment(
                    prev.endMs,
                    ad.startMs,
                    prev.type,
                    null,
                    if (cues.isEmpty()) BETWEEN_BARE else BETWEEN_CUED,
                    setOf(BETWEEN) + cues.map { "cue:$it" },
                )
            }

            else -> Unit
        }
        out += ad
        out
    }

    /** [a] and [b] (gap [gap] ms) are pieces of one read: same sponsor, one skips, the gap names the sponsor. */
    private fun sameRead(a: AdSegment, b: AdSegment, gap: Long, textIn: (Long, Long) -> String): Boolean {
        val sponsor = a.sponsor?.let(TitleMatch::fold)?.trim().orEmpty()
        val ok =
            gap <= SAME_SPONSOR_MS && sponsor.isNotEmpty() && b.sponsor?.let(TitleMatch::fold)?.trim() == sponsor &&
                maxOf(a.confidence, b.confidence) >= SKIP && SelfPromo.SIGNAL !in a.signals + b.signals
        return ok && Regex(NOT_WORD_BEFORE + Regex.escape(sponsor) + NOT_WORD_AFTER)
            .containsMatchIn(TitleMatch.fold(textIn(a.endMs, b.startMs)))
    }

    /** A passage one signal found; [sources] empty for cue clusters. */
    private data class Candidate(val span: LineSpan, val base: Float, val sources: Set<String>)

    /** Overlapping or touching candidates become one; both classifier and memory on it add [AGREE]. */
    private fun combine(candidates: List<Candidate>): List<Candidate> =
        candidates.sortedBy { it.span.first }.fold(mutableListOf<Candidate>()) { out, c ->
            val prev = out.lastOrNull()
            if (prev != null && c.span.first <= prev.span.last + 1) {
                out[out.lastIndex] = Candidate(
                    LineSpan(prev.span.first, maxOf(prev.span.last, c.span.last), prev.span.sponsor ?: c.span.sponsor),
                    maxOf(prev.base, c.base),
                    prev.sources + c.sources,
                )
            } else {
                out += c
            }
            out
        }.map { if (LLM in it.sources && MEMORY in it.sources) it.copy(base = it.base + AGREE) else it }

    private fun memoryBase(containment: Float): Float {
        val over = (containment - ReadPrints.MIN_CONTAINMENT) / (1 - ReadPrints.MIN_CONTAINMENT)
        return MEMORY_BASE + MEMORY_SLOPE * over.coerceIn(0f, 1f)
    }

    private fun score(base: Float, cues: Set<String>, atEdge: Boolean, lengthMs: Long, synced: Boolean): Float {
        var c = base
        if (AdCues.CODE in cues || AdCues.SPONSOR in cues || KNOWN_SPONSOR in cues) c += STRONG_CUE
        if (AdCues.URL in cues) c += URL_CUE
        if (AdCues.OFFER in cues || AdCues.DISCLAIMER in cues) c += OFFER_CUE
        if (atEdge) c += POSITION
        // Capped before the penalties, so piled-up cues can't lift a suspiciously long or unsynced span to a skip.
        c = c.coerceAtMost(MAX_CONFIDENCE)
        if (lengthMs > LONG_MS) c -= LONG_PENALTY
        if (!synced) c *= UNSYNCED_FACTOR
        // Two decimals: in floats 0.65 + 0.15 is 0.79999995, below the skip threshold (seen on the Pixel,
        // 2026-12-07: Quince and Tanium in Kettle were marked, never skipped).
        return (c * PERCENT).roundToInt() / PERCENT
    }

    /** Without a classifier: lines with a strong cue plus a second cue, with one line of context each side. */
    private fun cueClusters(cues: List<Set<String>>): List<LineSpan> = merge(
        cues.withIndex().filter { (_, c) ->
            (AdCues.CODE in c || AdCues.SPONSOR in c || KNOWN_SPONSOR in c) && c.size >= 2
        }.map { (i, _) -> LineSpan(maxOf(0, i - 1), minOf(cues.lastIndex, i + 1)) },
    )

    /** A sponsor of an earlier read of the show is named (S3-01 d). */
    const val KNOWN_SPONSOR = "known_sponsor"
    private const val LLM = "llm"
    private const val NOT_WORD_BEFORE = """(?<![\p{L}\p{N}])"""
    private const val NOT_WORD_AFTER = """(?![\p{L}\p{N}])"""
    private const val MEMORY = "memory"
    private const val EDGE_SLACK_MS = 1_000L
    private const val PERCENT = 100f
}
