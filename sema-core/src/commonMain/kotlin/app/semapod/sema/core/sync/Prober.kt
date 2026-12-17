/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sync

import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import kotlin.math.abs

/** Content located in the file: its offset (file − publisher time) and the recognized words' extent. */
internal data class Anchor(val offset: Long, val firstMs: Long, val lastMs: Long)

/** Recognition of file stretches for [InsertionFinder], and what they mean against the transcript. */
internal class Prober(
    private val index: TranscriptIndex,
    private val audioMs: Long,
    private val publisherMs: Long?,
    private val config: InsertionFinder.Config,
    private val probe: suspend (TimeRange) -> List<Word>,
) {
    /** Audio recognized so far: the cost. */
    var probedMs = 0L
        private set

    /** Recognizes [from]..[to]; content at one of the [expected] offsets is confirmed, else searched for freely. */
    suspend fun look(from: Long, to: Long, vararg expected: Anchor): Anchor? {
        val range = clamp(from, to)
        val words = hear(from, to) ?: return null
        val extra = publisherMs?.let { maxOf(audioMs - it, 0) } ?: config.unknownExtraMs
        val found = expected.firstNotNullOfOrNull {
            index.confirm(words, it.offset, config.confirmTolMs, config.minConfirmScore)
        } ?: index.match(
            words,
            publisherFrom = range.startMs - extra - config.searchMarginMs,
            publisherTo = range.endMs + config.searchMarginMs,
            clusterMs = config.clusterMs,
            minVotes = config.minVotes,
        )
        return found?.let { Anchor(it.offsetMs, it.firstMs, it.lastMs) }
    }

    /**
     * Before an edge is trusted, a second look: a window overlapping [CONTINUATION_OVERLAP_MS] of the known content
     * (so it always has the evidence to confirm) and reaching past the [edge]. A probe can stop matching early
     * (misheard words, a pause); if this one's run reaches more than [CONTINUATION_MARGIN_MS] further, the content
     * goes on and the returned anchor says how far.
     */
    suspend fun continuation(edge: Long, offset: Long, forward: Boolean): Anchor? {
        val reach = config.windowMs - CONTINUATION_OVERLAP_MS
        val from = if (forward) edge - CONTINUATION_OVERLAP_MS else edge - reach
        val to = if (forward) edge + reach else edge + CONTINUATION_OVERLAP_MS
        val m = hear(from, to)?.let { index.confirm(it, offset, config.confirmTolMs, config.minConfirmScore) }
        val further = m != null &&
            if (forward) m.lastMs > edge + CONTINUATION_MARGIN_MS else m.firstMs < edge - CONTINUATION_MARGIN_MS
        return m?.takeIf { further }?.let { Anchor(it.offsetMs, it.firstMs, it.lastMs) }
    }

    fun near(x: Anchor, y: Anchor) = abs(x.offset - y.offset) <= config.tolMs

    /**
     * Content with neither [a]'s nor [b]'s offset but one between theirs: another break inside their gap.
     * Inserted audio only ever adds to the offset, so an offset outside that range is ad speech that happened to
     * match the transcript somewhere.
     */
    fun isOther(m: Anchor, a: Anchor, b: Anchor) = !near(m, a) && !near(m, b) && between(m, a, b)

    fun between(m: Anchor, a: Anchor, b: Anchor) =
        m.offset in minOf(a.offset, b.offset) - config.tolMs..maxOf(a.offset, b.offset) + config.tolMs

    private suspend fun hear(from: Long, to: Long): List<Word>? {
        val range = clamp(from, to)
        if (range.durationMs < MIN_PROBE_MS) return null
        probedMs += range.durationMs
        return probe(range)
    }

    private fun clamp(from: Long, to: Long) = TimeRange(from.coerceIn(0, audioMs), to.coerceIn(0, audioMs))

    companion object {
        const val MIN_PROBE_MS = 3_000L
        private const val CONTINUATION_OVERLAP_MS = 4_000L
        private const val CONTINUATION_MARGIN_MS = 1_000L
    }
}
