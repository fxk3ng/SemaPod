/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.TimeRange
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.math.abs

/** A stretch of the stream that is the analysed copy shifted by [shiftMs]: analysed time = stream time − shift. */
data class Piece(val startMs: Long, val endMs: Long, val shiftMs: Long) {
    val analysedStartMs get() = startMs - shiftMs
    val analysedEndMs get() = endMs - shiftMs
}

/** Between two [Piece]s (or before the first, after the last): what the stream and the analysed copy hold there. */
data class Gap(val stream: TimeRange, val analysed: TimeRange)

/**
 * Another fill of a stream matched to the analysed copy (S5-71, ADR-034): [pieces] of the show's own audio found in
 * both, the [gaps] between them, for the first [coveredMs] of a stream [bytes] long ([complete]: all of it).
 */
data class StreamMap(
    val bytes: Long,
    val coveredMs: Long,
    val complete: Boolean,
    val pieces: List<Piece>,
    val gaps: List<Gap>,
) {
    /**
     * The analysed copy's [ads] on the stream's timeline, and the stream's own inserted ads ([StreamMatch.inserted]).
     * An ad keeps its place where at least half of it is found in the stream; one that the stream doesn't hold (an ad
     * inserted into the analysed copy only) goes.
     */
    fun <T> ads(
        ads: List<T>,
        range: (T) -> TimeRange,
        moved: (T, TimeRange) -> T,
        inserted: (TimeRange) -> T,
    ): List<T> {
        val kept = ads.mapNotNull { ad -> streamRange(range(ad))?.let { moved(ad, it) } }
        val analysedAds = ads.map(range)
        val own = gaps.mapNotNull { StreamMatch.inserted(it, analysedAds) }.map(inserted)
        return (kept + own).sortedBy { range(it).startMs }
    }

    /** [analysed] on the stream's timeline, or null when less than half of it is found there. */
    fun streamRange(analysed: TimeRange): TimeRange? {
        var found = 0L
        var from = Long.MAX_VALUE
        var to = Long.MIN_VALUE
        for (p in pieces) {
            val a = maxOf(analysed.startMs, p.analysedStartMs)
            val b = minOf(analysed.endMs, p.analysedEndMs)
            if (b <= a) continue
            found += b - a
            from = minOf(from, a + p.shiftMs)
            to = maxOf(to, b + p.shiftMs)
        }
        val length = analysed.endMs - analysed.startMs
        return if (length > 0 && found * 2 >= length) TimeRange(from, to) else null
    }

    fun encode(): String = JsonObject(
        mapOf(
            "bytes" to JsonPrimitive(bytes),
            "covered" to JsonPrimitive(coveredMs),
            "complete" to JsonPrimitive(complete),
            "pieces" to JsonArray(pieces.map { longs(it.startMs, it.endMs, it.shiftMs) }),
            "gaps" to JsonArray(
                gaps.map { longs(it.stream.startMs, it.stream.endMs, it.analysed.startMs, it.analysed.endMs) },
            ),
        ),
    ).toString()

    companion object {
        /** Unreadable payloads are no map. */
        fun decode(payload: String?): StreamMap? = payload?.let { text ->
            runCatching {
                val o = Json.parseToJsonElement(text).jsonObject
                fun rows(key: String) = o.getValue(key).jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.long } }
                StreamMap(
                    bytes = o.getValue("bytes").jsonPrimitive.long,
                    coveredMs = o.getValue("covered").jsonPrimitive.long,
                    complete = o.getValue("complete").jsonPrimitive.boolean,
                    pieces = rows("pieces").map { (start, end, shift) -> Piece(start, end, shift) },
                    gaps = rows("gaps").map { (s0, s1, a0, a1) -> Gap(TimeRange(s0, s1), TimeRange(a0, a1)) },
                )
            }.getOrNull()
        }

        private fun longs(vararg v: Long) = JsonArray(v.map(::JsonPrimitive))
    }
}

/**
 * S5-71 (ADR-034): a stream matched to the analysed copy by sound. Hosts that insert ads per download serve every
 * fetch with other spots of other lengths, so the analysis's times are wrong in a stream fetched later, and its ads
 * were only marked there (S5-26). The show's own audio is the same in both fills, only shifted around the inserted
 * spots.
 *
 * - **Print:** the analysed copy's [Landmarks], [thin]ned to one in [KEEP] (by hash, so both sides keep the same
 *   ones): about 70 KB an hour as stored.
 * - **Match:** every landmark of the stream votes for the shift to the analysed landmarks with its hash; per block
 *   of [BLOCK_FRAMES] (≈ 10 s) the shift with [MIN_VOTES] or more (± 1 frame) wins. Neighbouring blocks with the
 *   same shift are one [Piece]; its edges are the first and last landmarks that agree with it.
 * - **Inserted:** a [Gap] of [MIN_INSERT_MS] or more on the stream's side is an ad of the stream's own when the
 *   shift changes across it (the two sides differ in length by [LENGTH_SLACK_MS] or more), or when the analysed
 *   copy had an ad there. Its edges move [MARGIN_MS] inwards: a piece's edge is its first or last kept landmark,
 *   which may lie a little inside the show's audio, and that audio is never skipped.
 */
object StreamMatch {
    /** The analysed copy's print ([EpisodePrint]), stored by SPOTS. */
    const val PRINT_KEY = "audio:print"

    /** The [StreamMap] of the stream fetched last. */
    const val MAP_KEY = "audio:stream_map"

    const val KEEP = 8
    const val BLOCK_FRAMES = 312
    const val MIN_VOTES = 6
    const val MIN_INSERT_MS = 5_000L
    const val LENGTH_SLACK_MS = 1_000L
    const val MARGIN_MS = 1_000L

    /** A hash this common in the analysed copy (silence, a steady tone) says nothing about where. */
    private const val MAX_PARTNERS = 64

    /** The landmarks both sides keep: one in [KEEP], chosen by a mix of the hash's bits. */
    fun thin(p: Prints): Prints {
        val keep = (0 until p.size).filter { kept(p.hashes[it]) }
        return Prints(IntArray(keep.size) { p.hashes[keep[it]] }, IntArray(keep.size) { p.frames[keep[it]] })
    }

    private fun kept(hash: Int) = ((hash * MIX) ushr MIX_SHIFT) % KEEP == 0

    /**
     * Pieces and gaps of [stream] (its first [streamMs] decoded, a file [bytes] long, [complete] when that is all of
     * it) against [analysed]. Both print sides are thinned here, so a full print may be passed.
     */
    fun align(analysed: EpisodePrint, stream: Prints, streamMs: Long, bytes: Long, complete: Boolean): StreamMap {
        val a = thin(analysed.prints)
        val s = thin(stream)
        val table = Partners(a)
        val shifts = IntArray(s.size) { NONE }
        val blocks = HashMap<Int, HashMap<Int, Int>>()
        for (i in 0 until s.size) {
            table.each(s.hashes[i]) { af ->
                val d = s.frames[i] - af
                val votes = blocks.getOrPut(s.frames[i] / BLOCK_FRAMES) { HashMap() }
                votes[d] = (votes[d] ?: 0) + 1
            }
        }
        val best = blocks.mapValues { (_, votes) -> winner(votes) }.filterValues { it != null }.mapValues { it.value!! }
        // Each landmark agreeing with its block's winner, or a neighbour's (a block may straddle two pieces), marks
        // where that shift holds.
        for (i in 0 until s.size) {
            val b = s.frames[i] / BLOCK_FRAMES
            val candidates = listOfNotNull(best[b], best[b - 1], best[b + 1]).distinct()
            if (candidates.isEmpty()) continue
            table.each(s.hashes[i]) { af ->
                val d = s.frames[i] - af
                if (shifts[i] == NONE) candidates.firstOrNull { abs(d - it) <= 1 }?.let { shifts[i] = it }
            }
        }
        val pieces = pieces(s.frames, shifts)
        return StreamMap(bytes, streamMs, complete, pieces, gaps(pieces, streamMs, analysed.durationMs, complete))
    }

    /** The shift with the most votes (± 1 frame), when it has [MIN_VOTES]. */
    private fun winner(votes: Map<Int, Int>): Int? {
        var top: Int? = null
        var score = 0
        for (d in votes.keys) {
            val n = (votes[d - 1] ?: 0) + votes.getValue(d) + (votes[d + 1] ?: 0)
            val tieLower = n == score && d < (top ?: Int.MAX_VALUE)
            if (n > score || tieLower) {
                top = d
                score = n
            }
        }
        return top.takeIf { score >= MIN_VOTES }
    }

    /** Runs of agreeing landmarks with one shift (± 1 frame) are pieces, from the first to the last of each run. */
    private fun pieces(frames: IntArray, shifts: IntArray): List<Piece> {
        val out = mutableListOf<Piece>()
        var start = -1
        var last = -1
        var shift = NONE
        fun close() {
            if (start >= 0 && last > start) {
                out += Piece(ms(start), ms(last + 1), shift.toLong() * Landmarks.HOP_MS)
            }
        }
        for (i in frames.indices) {
            val d = shifts[i]
            if (d == NONE) continue
            if (start < 0 || abs(d - shift) > 1) {
                close()
                start = frames[i]
                shift = d
            }
            last = frames[i]
        }
        close()
        return out
    }

    private fun gaps(pieces: List<Piece>, streamMs: Long, analysedMs: Long, complete: Boolean): List<Gap> {
        if (pieces.isEmpty()) return emptyList()
        val out = mutableListOf<Gap>()
        val first = pieces.first()
        out += Gap(TimeRange(0, first.startMs), TimeRange(0, maxOf(0, first.analysedStartMs)))
        pieces.zipWithNext { p, q ->
            out += Gap(
                TimeRange(p.endMs, maxOf(p.endMs, q.startMs)),
                TimeRange(p.analysedEndMs, maxOf(p.analysedEndMs, q.analysedStartMs)),
            )
        }
        val last = pieces.last()
        if (complete) {
            out += Gap(
                TimeRange(last.endMs, maxOf(last.endMs, streamMs)),
                TimeRange(last.analysedEndMs, maxOf(last.analysedEndMs, analysedMs)),
            )
        }
        return out.filter { it.stream.endMs > it.stream.startMs || it.analysed.endMs > it.analysed.startMs }
    }

    /** [gap]'s stream side as an inserted ad (see the rules above), or null. [ads]: the analysed copy's. */
    fun inserted(gap: Gap, ads: List<TimeRange>): TimeRange? {
        val ls = gap.stream.endMs - gap.stream.startMs
        val la = gap.analysed.endMs - gap.analysed.startMs
        val wasAd = la > 0 && ads.any { overlap(it, gap.analysed) * 2 >= la }
        val ad = ls >= MIN_INSERT_MS && (abs(ls - la) >= LENGTH_SLACK_MS || wasAd)
        return if (ad) TimeRange(gap.stream.startMs + MARGIN_MS, gap.stream.endMs - MARGIN_MS) else null
    }

    private fun overlap(a: TimeRange, b: TimeRange) = maxOf(0, minOf(a.endMs, b.endMs) - maxOf(a.startMs, b.startMs))

    private fun ms(frame: Int) = frame.toLong() * Landmarks.HOP_MS

    /** The analysed landmarks by hash: one sorted long each, hash · frame. */
    private class Partners(p: Prints) {
        private val entries = LongArray(p.size) { (p.hashes[it].toLong() shl FRAME_BITS) or p.frames[it].toLong() }
            .also { it.sort() }

        inline fun each(hash: Int, visit: (frame: Int) -> Unit) {
            val lo = hash.toLong() shl FRAME_BITS
            var i = lowerBound(lo)
            val end = upperBound(i, hash.toLong())
            if (end - i > MAX_PARTNERS) return
            while (i < end) visit((entries[i++] and FRAME_MASK).toInt())
        }

        private fun lowerBound(v: Long): Int {
            var a = 0
            var b = entries.size
            while (a < b) {
                val m = (a + b) ushr 1
                if (entries[m] < v) a = m + 1 else b = m
            }
            return a
        }

        private fun upperBound(from: Int, hash: Long): Int {
            var i = from
            while (i < entries.size && entries[i] ushr FRAME_BITS == hash) i++
            return i
        }
    }

    private const val NONE = Int.MIN_VALUE
    private const val MIX = -0x61c88647 // 0x9E3779B9, Knuth's multiplicative hash
    private const val MIX_SHIFT = 16
    private const val FRAME_BITS = 32
    private const val FRAME_MASK = 0xFFFFFFFFL
}
