/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sync

/**
 * Narrows the gap between two content anchors with different offsets down to the inserted audio's edges
 * (ADR-015): bisect the gap; once a probe lands in the ad, bisect each edge against it; for the last window,
 * probe centred on the edge so half the window is known content. An edge is pinned only when content stops
 * inside a window and a second, overlapping look confirms it doesn't go on. Content with a third offset splits
 * the gap (two breaks within one coarse step).
 */
internal class EdgeRefiner(private val p: Prober, private val config: InsertionFinder.Config) {
    /**
     * The unknown stretch between two content anchors. [adLo]..[adHi] is audio known not to be content, once a
     * probe found some: each edge is bisected against it.
     */
    private class Gap(var lo: Long, var hi: Long, var loPinned: Boolean) {
        var hiPinned = false
        var adLo: Long? = null
        var adHi: Long? = null

        /** Content with neither side's offset: another break inside the gap. */
        var other: Anchor? = null

        /** Offsets measured at the edges themselves (publisher timing error varies cue by cue). */
        var loOffset: Long? = null
        var hiOffset: Long? = null

        val settled get() = other != null || (loPinned && hiPinned)
    }

    suspend fun refine(a: Anchor, b: Anchor, depth: Int = 0): List<Insertion> {
        val shift = b.offset - a.offset
        val g = Gap(a.lastMs, b.firstMs, loPinned = a.lastMs == 0L) // a pre-roll starts at 0
        var split: Anchor? = null
        var steps = 0
        while (split == null && !g.settled && steps++ < config.maxRefine) {
            if (g.adLo == null && g.hi - g.lo - shift > 2 * config.windowMs) {
                split = probeMiddle(g, a, b)
            } else if (!stepEdges(g, a, b)) {
                break
            }
        }
        // More content between the edges than the shift explains (both pinned, or stalled): another break hides in
        // the gap, e.g. two within one coarse step. Find the content between them and refine both halves.
        split = split ?: g.other
        if (split == null && g.hi - g.lo - shift > config.tolMs) split = scan(g.lo, g.hi, a, b)
        return split?.takeIf { depth < MAX_DEPTH }?.let { refine(a, it, depth + 1) + refine(it, b, depth + 1) }
            ?: listOf(insertion(a, shift, g))
    }

    /** Probes the middle of the gap; returns content with a third offset (another break inside the gap). */
    private suspend fun probeMiddle(g: Gap, a: Anchor, b: Anchor): Anchor? {
        val x = (g.lo + g.hi) / 2
        val m = p.look(x - config.windowMs / 2, x + config.windowMs / 2, a, b)?.takeIf { p.between(it, a, b) }
        when {
            m == null -> g.adLo = x.also { g.adHi = it }
            p.near(m, a) -> g.lo = maxOf(g.lo, m.lastMs)
            p.near(m, b) -> g.hi = minOf(g.hi, m.firstMs)
            else -> return m
        }
        return null
    }

    /** One probe per unpinned side. False when neither learned anything (stalled). */
    private suspend fun stepEdges(g: Gap, a: Anchor, b: Anchor): Boolean {
        val lo = !g.loPinned && stepLo(g, a, b)
        val hi = !g.hiPinned && stepHi(g, a, b)
        return lo || hi
    }

    /** Bisects towards the known ad audio, else probes centred on the edge. True when the bracket or edge moved. */
    private suspend fun stepLo(g: Gap, a: Anchor, b: Anchor): Boolean {
        val half = config.edgeWindowMs / 2
        val before = g.lo
        val x = g.adLo?.takeIf { it - g.lo > config.windowMs }?.let { (g.lo + it) / 2 } ?: g.lo
        val m = p.look(x - half, x + half, a)
        if (m != null && p.isOther(m, a, b)) g.other = m
        val bracketed = m == null && x != g.lo
        if (bracketed) g.adLo = x
        m?.takeIf { p.near(it, a) }?.let { settleLo(g, a, it, windowEnd = x + half) }
        return bracketed || g.loPinned || g.lo - before >= MIN_PROGRESS_MS
    }

    private suspend fun stepHi(g: Gap, a: Anchor, b: Anchor): Boolean {
        val half = config.edgeWindowMs / 2
        val before = g.hi
        val x = g.adHi?.takeIf { g.hi - it > config.windowMs }?.let { (it + g.hi) / 2 } ?: g.hi
        val m = p.look(x - half, x + half, b)
        if (m != null && p.isOther(m, a, b)) g.other = m
        val bracketed = m == null && x != g.hi
        if (bracketed) g.adHi = x
        m?.takeIf { p.near(it, b) }?.let { settleHi(g, b, it, windowStart = x - half) }
        return bracketed || g.hiPinned || before - g.hi >= MIN_PROGRESS_MS
    }

    /** Content [f] seen before the gap: an edge if it stops inside its window and doesn't go on (second look). */
    private suspend fun settleLo(g: Gap, a: Anchor, f: Anchor, windowEnd: Long) {
        g.lo = maxOf(g.lo, f.lastMs)
        g.loOffset = f.offset
        val edge = f.lastMs < windowEnd - PIN_MARGIN_MS
        val more = if (edge) p.continuation(f.lastMs, f.offset, forward = true) else null
        more?.let { g.lo = maxOf(g.lo, it.lastMs) }
        g.loPinned = edge && more == null
        // A pinned edge is its own measurement: an earlier look may have run on into the ad by chance.
        if (g.loPinned) g.lo = maxOf(a.lastMs, f.lastMs)
    }

    private suspend fun settleHi(g: Gap, b: Anchor, f: Anchor, windowStart: Long) {
        g.hi = minOf(g.hi, f.firstMs)
        g.hiOffset = f.offset
        val edge = f.firstMs > maxOf(windowStart, 0) + PIN_MARGIN_MS
        val more = if (edge) p.continuation(f.firstMs, f.offset, forward = false) else null
        more?.let { g.hi = minOf(g.hi, it.firstMs) }
        g.hiPinned = edge && more == null
        if (g.hiPinned) g.hi = minOf(b.firstMs, f.firstMs)
    }

    /** Content inside the gap with an offset between [a]'s and [b]'s, probing window by window. */
    private suspend fun scan(lo: Long, hi: Long, a: Anchor, b: Anchor): Anchor? {
        var x = lo + config.windowMs
        while (x < hi - config.windowMs) {
            val m = p.look(x - config.windowMs / 2, x + config.windowMs / 2)
            if (m != null && p.isOther(m, a, b)) return m
            x += config.windowMs
        }
        return null
    }

    private fun insertion(a: Anchor, shift: Long, g: Gap): Insertion {
        val start = (g.lo + config.padMs).coerceAtMost(g.hi)
        val ad = shift > 0
        return Insertion(
            cleanMs = cleanMs(a, shift, g),
            adStartMs = if (ad) start else g.lo,
            adEndMs = if (ad) (g.hi - config.padMs).coerceAtLeast(start) else g.lo,
            shiftMs = shift,
            converged = g.loPinned && g.hiPinned,
        )
    }

    /**
     * Where the break sits in publisher time: midway between the last word before and the first after, each placed
     * with the offset measured right there, so words near the break land on the correct side of it.
     */
    private fun cleanMs(a: Anchor, shift: Long, g: Gap): Long {
        val before = g.lo - (g.loOffset ?: a.offset)
        val after = g.hi - (g.hiOffset ?: (a.offset + shift))
        return if (g.lo == 0L) 0 else ((before + after) / 2).coerceAtLeast(before)
    }

    private companion object {
        const val MAX_DEPTH = 3
        const val MIN_PROGRESS_MS = 500L

        /** Content ending this far before a window's end is a real edge: a few misheard words leave smaller gaps. */
        const val PIN_MARGIN_MS = 2_000L
    }
}
