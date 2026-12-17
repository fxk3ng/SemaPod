/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sync

import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import kotlin.math.abs

/**
 * Finds dynamically inserted audio (ads the host splices into each download) by listening to short probes of the
 * file and locating what was said in the publisher transcript (S2-03b, ADR-015).
 *
 * 1. Coarse: [Config.windowMs] probes on a grid of [Config.stepMs]. Each probe that matches gives an offset (file
 *    time − publisher time). Equal offsets = same stretch; a jump = audio inserted between two probes. Inserted audio
 *    only ever adds to the offset, so between two equal offsets there is nothing to find: only the first and the last
 *    point, the halves between unequal ones, and one point at least every [Config.trustMs] are probed (S5-43).
 * 2. Each jump is refined by [EdgeRefiner] to the last content word before and the first after, measured in the
 *    file itself, so the edges don't depend on the publisher's (interpolated) timestamps.
 * 3. A pre-roll is a jump from a virtual anchor at 0; a post-roll is audio past the publisher's declared length.
 *
 * Measured in simulation (ADR-015): ~10 % of the episode recognized (16 % before S5-43, at the same accuracy); edges
 * leave ~0.9 s of ad (median, mostly the deliberate [Config.padMs]) and cut no content beyond the pad.
 */
class InsertionFinder(
    index: TranscriptIndex,
    private val audioMs: Long,
    /** The publisher's length (feed duration), null if unknown. */
    private val publisherMs: Long?,
    /** End of the last transcript word, publisher time. */
    private val transcriptEndMs: Long,
    private val config: Config = Config(),
    probe: suspend (TimeRange) -> List<Word>,
) {
    data class Config(
        val stepMs: Long = 120_000,
        /** Equal offsets this far apart vouch for what lies between them (an ad swapped for another hides there). */
        val trustMs: Long = 600_000,
        val windowMs: Long = 12_000,
        /** Offsets closer than this are one stretch: publisher timestamps may be interpolated within cues. */
        val tolMs: Long = 6_000,
        /** Probes centred on an edge: half known content, so even a few recognized words confirm it. */
        val edgeWindowMs: Long = 16_000,
        val maxRefine: Int = 12,
        /** Vote cluster width of a free search: two cues' interpolation errors apart. */
        val clusterMs: Long = 4_000,
        val minVotes: Int = 3,
        /**
         * How far off content may be from an expected offset, and the evidence (nats) to confirm it there.
         * Calibrated in simulation (16–30 % WER): pure-ad windows score up to ~20, edge windows with 8 s of
         * content at least ~23.
         */
        val confirmTolMs: Long = 3_000,
        val minConfirmScore: Double = 21.0,
        val minPostRollMs: Long = 10_000,
        /** Without a feed duration, untranscribed outro music may run this long past the last word. */
        val noFeedSlackMs: Long = 30_000,
        val searchMarginMs: Long = 60_000,
        /** Without a feed duration, the most inserted audio searched for. */
        val unknownExtraMs: Long = 900_000,
        /** Kept from the content side at each edge: skipping content is worse than hearing a second of ad. */
        val padMs: Long = 1_000,
    )

    private val prober = Prober(index, audioMs, publisherMs, config, probe)
    private val refiner = EdgeRefiner(prober, config)

    suspend fun find(): SyncMap {
        val pieces = pieces(dropOutliers(coarse()))
        if (pieces.isEmpty()) return SyncMap.IDENTITY.copy(probedMs = prober.probedMs) // nothing matched: keep times
        val offsets = pieces.map { p -> p.map { it.offset }.sorted()[p.size / 2] }
        val first = { k: Int -> pieces[k].first().copy(offset = offsets[k]) }
        val last = { k: Int -> pieces[k].last().copy(offset = offsets[k]) }
        val insertions = mutableListOf<Insertion>()
        val preRoll = offsets.first() > config.tolMs
        // A pre-roll has no content before it to protect: it starts at 0, not at the content-side pad.
        if (preRoll) {
            insertions += refiner.refine(Anchor(0, 0, 0), first(0)).mapIndexed { k, ins ->
                if (k == 0 && ins.adStartMs <= config.padMs) ins.copy(adStartMs = 0) else ins
            }
        }
        for (k in 0 until pieces.lastIndex) insertions += refiner.refine(last(k), first(k + 1))
        postRoll(last(pieces.lastIndex))?.let { insertions += it }
        return SyncMap(if (preRoll) 0 else offsets.first(), insertions.sortedBy { it.cleanMs }, prober.probedMs)
    }

    private suspend fun coarse(): List<Anchor> {
        val grid = generateSequence(0L) { it + config.stepMs }
            .takeWhile { it + Prober.MIN_PROBE_MS <= audioMs }
            .toList()
        val seen = mutableMapOf<Int, Anchor?>()
        suspend fun look(k: Int): Anchor? {
            if (k !in seen) seen[k] = prober.look(grid[k], grid[k] + config.windowMs)
            return seen[k]
        }

        /** A point between two anchors to look at next; null when nothing can be between them. */
        suspend fun between(lo: Int, hi: Int): Int? {
            val same = prober.near(checkNotNull(seen[lo]), checkNotNull(seen[hi]))
            val middle = (lo + hi) / 2
            val inside = (lo + 1 until hi).sortedBy { abs(it - middle) }
            val tries = when {
                !same -> inside
                grid[hi] - grid[lo] > config.trustMs -> inside.take(SAME_TRIES)
                else -> emptyList()
            }
            return tries.firstOrNull { look(it) != null }
        }

        suspend fun settle(lo: Int, hi: Int) {
            between(lo, hi)?.let { mid ->
                settle(lo, mid)
                settle(mid, hi)
            }
        }
        val first = grid.indices.firstOrNull { look(it) != null } ?: return emptyList()
        val last = grid.indices.reversed().first { look(it) != null } // last {} would look at all of them
        settle(first, last)
        return seen.entries.sortedBy { it.key }.mapNotNull { it.value }
    }

    /** A single anchor disagreeing with both neighbours, which agree with each other, is a false match. */
    private fun dropOutliers(a: List<Anchor>): List<Anchor> = a.filterIndexed { k, x ->
        val prev = a.getOrNull(k - 1)
        val next = a.getOrNull(k + 1)
        prev == null || next == null || prober.near(prev, next) || prober.near(x, prev) || prober.near(x, next)
    }

    private fun pieces(a: List<Anchor>): List<List<Anchor>> = buildList<MutableList<Anchor>> {
        a.forEach { x -> if (isEmpty() || !prober.near(last().last(), x)) add(mutableListOf(x)) else last() += x }
    }

    private fun postRoll(last: Anchor): Insertion? {
        // Never before the transcript's last word: some feeds declare a wrong (too short) duration.
        val contentEnd = maxOf(publisherMs ?: (transcriptEndMs + config.noFeedSlackMs), transcriptEndMs) + last.offset
        val start = maxOf(contentEnd, last.lastMs + config.padMs)
        return if (audioMs - start > config.minPostRollMs) {
            Insertion(start - last.offset, start, audioMs, audioMs - start, converged = publisherMs != null)
        } else {
            null
        }
    }

    private companion object {
        /** Points tried between two equal offsets before they count as one stretch: music and noise match nothing. */
        const val SAME_TRIES = 3
    }
}
