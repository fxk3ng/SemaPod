/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.text.Scripts

/** A sentence-sized piece of the transcript; ad edges are found to line precision. */
data class TranscriptLine(val startMs: Long, val endMs: Long, val text: String)

/**
 * Words → lines for the ad classifier (S3-01). A line ends after a sentence once it's [MIN_LINE_MS] long, at a
 * pause of [PAUSE_MS], or at [MAX_LINE_MS]. Short lines make sharp ad edges; the minimum keeps "Ja." and "Genau."
 * from becoming lines of their own, which would cost tokens and confuse the numbering.
 */
object TranscriptLines {
    const val MIN_LINE_MS = 3_000L
    const val MAX_LINE_MS = 20_000L
    const val PAUSE_MS = 1_500L

    /** No words for this long: audio that isn't recognised yet, or music. */
    const val RUN_GAP_MS = 15_000L

    private val SENTENCE_END = Regex("""[.?!…。．！？؟۔।]["'”»)」』）]*$""")

    fun of(words: List<SemWord>): List<TranscriptLine> {
        val lines = mutableListOf<TranscriptLine>()
        var current = mutableListOf<SemWord>()
        fun flush() {
            if (current.isEmpty()) return
            lines +=
                TranscriptLine(
                    current.first().startMs,
                    current.last().endMs,
                    Scripts.join(current.map { it.text }),
                )
            current = mutableListOf()
        }
        words.forEachIndexed { i, w ->
            current += w
            val length = w.endMs - current.first().startMs
            val next = words.getOrNull(i + 1)
            val pause = next != null && next.startMs - w.endMs >= PAUSE_MS
            val sentence = length >= MIN_LINE_MS && SENTENCE_END.containsMatchIn(w.text)
            if (pause || sentence || length >= MAX_LINE_MS) flush()
        }
        flush()
        return lines
    }

    /** Stretches of [lines] without a gap of [RUN_GAP_MS], as index ranges. */
    fun runs(lines: List<TranscriptLine>): List<IntRange> {
        val starts = lines.indices.filter { i ->
            i == 0 || lines[i].startMs - lines[i - 1].endMs >= RUN_GAP_MS
        }
        return starts.mapIndexed { k, from -> from until (starts.getOrNull(k + 1) ?: lines.size) }
    }
}
