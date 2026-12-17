/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.video

import app.semapod.feature.clips.ClipCut
import app.semapod.feature.clips.ClipLine
import app.semapod.sema.core.text.Scripts

/** A few words shown together, in the clip's own time (ads left out don't count). */
data class Caption(val startMs: Long, val endMs: Long, val text: String, val speaker: String? = null)

/**
 * Live captions of a clip (S4-04): the transcript's words in groups short enough to read at a glance, broken at
 * sentences, pauses and changes of speaker. Without word times a line's words are spread over its time by length.
 */
object Captions {
    const val MAX_CHARS = 72
    private const val SENTENCE_CHARS = 24
    private const val PAUSE_MS = 700L

    /** A caption stays until the next one when that comes this soon; else it goes [LINGER_MS] after its last word. */
    private const val BRIDGE_MS = 1_200L
    private const val LINGER_MS = 400L

    fun of(cut: ClipCut, words: List<ClipLine>, lines: List<ClipLine>): List<Caption> {
        val heard = lines.filter { it.endMs > cut.range.startMs && it.startMs < cut.range.endMs }
        val timed = words.filter { it.mid in cut.range }
            .map { w -> w.copy(speaker = heard.lastOrNull { it.startMs <= w.mid }?.speaker) }
            .ifEmpty { heard.flatMap(::spread) }
        val groups = mutableListOf<MutableList<ClipLine>>()
        timed.mapNotNull { inClip(cut, it) }.forEach { w ->
            val group = groups.lastOrNull()
            if (group == null || breaks(group, w)) groups += mutableListOf(w) else group += w
        }
        return groups.mapIndexed { i, g ->
            val end = g.last().endMs
            val next = groups.getOrNull(i + 1)?.first()?.startMs
            val until = when {
                next == null -> minOf(end + LINGER_MS, cut.lengthMs)
                next - end <= BRIDGE_MS -> next
                else -> end + LINGER_MS
            }
            Caption(g.first().startMs, until, text(g), g.first().speaker)
        }
    }

    private val ClipLine.mid get() = (startMs + endMs) / 2

    private fun breaks(group: List<ClipLine>, next: ClipLine): Boolean {
        val last = group.last()
        val length = text(group).length
        return next.speaker != last.speaker ||
            next.startMs - last.endMs > PAUSE_MS ||
            length + 1 + next.text.trim().length > MAX_CHARS ||
            (length >= SENTENCE_CHARS && last.text.trim().lastOrNull() in SENTENCE_END)
    }

    private fun text(words: List<ClipLine>) = Scripts.join(words.map { it.text.trim() }).replace(LOOSE, "$1")

    /** [w] moved to the clip's time; null when it lies in a part left out. */
    private fun inClip(cut: ClipCut, w: ClipLine): ClipLine? {
        val kept = cut.kept
        val i = kept.indexOfFirst { w.mid in it }
        if (i < 0 || w.text.isBlank()) return null
        val piece = kept[i]
        val shift = kept.take(i).sumOf { it.lengthMs } - piece.startMs
        return w.copy(
            startMs = w.startMs.coerceAtLeast(piece.startMs) + shift,
            endMs = w.endMs.coerceAtMost(piece.endMs) + shift,
        )
    }

    private fun spread(line: ClipLine): List<ClipLine> {
        val parts = line.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val total = parts.sumOf { it.length + 1 }.coerceAtLeast(1)
        val length = line.endMs - line.startMs
        var at = 0
        return parts.map { p ->
            val start = line.startMs + length * at / total
            at += p.length + 1
            ClipLine(start, line.startMs + length * at / total, p, line.speaker)
        }
    }

    private val SENTENCE_END = setOf('.', '?', '!', '…')

    /** A space before punctuation that came as a word of its own. */
    private val LOOSE = Regex("""\s+([.,;:?!…])""")
}
