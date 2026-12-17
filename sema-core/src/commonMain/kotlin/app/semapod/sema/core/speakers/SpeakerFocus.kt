/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.sem.Utterance

/** A stretch of an episode to jump over; [endMs] null: to the end of the episode. */
data class FocusSkip(val startMs: Long, val endMs: Long?)

/** One person's part of an episode. [name] null: the speaker has no name; [ids] are the diarizer's. */
data class TalkShare(val ids: Set<String>, val name: String?, val talkMs: Long, val share: Float)

/** S3-04: who talks how much, and hearing only one person. */
object SpeakerFocus {
    /** Heard before each of the person's turns, so an answer comes with the end of its question. */
    const val LEAD_IN_MS = 5_000L

    /** Heard after a turn: the last word's decay, which word timings tend to cut. */
    const val TAIL_MS = 400L

    /** A shorter gap isn't worth a jump: the others' half sentence in between stays. */
    const val MIN_SKIP_MS = 4_000L

    /** Less speech than this far from the person's other turns is "mhm", not a turn. */
    const val MIN_TURN_MS = 1_500L

    /**
     * What to jump over to hear only the speakers [ids]. Empty when they never take a turn: then nothing can be
     * focused, and jumping over the whole episode would be wrong.
     */
    fun skips(utterances: List<Utterance>, ids: Set<String>): List<FocusSkip> {
        val turns = utterances.filter { it.speakerId in ids }.sortedBy { it.startMs }
            .fold(mutableListOf<Turn>()) { acc, u ->
                val last = acc.lastOrNull()
                if (last != null && u.startMs - LEAD_IN_MS - last.endMs - TAIL_MS < MIN_SKIP_MS) {
                    acc[acc.lastIndex] =
                        Turn(last.startMs, maxOf(last.endMs, u.endMs), last.speechMs + u.endMs - u.startMs)
                } else {
                    acc += Turn(u.startMs, u.endMs, u.endMs - u.startMs)
                }
                acc
            }
            .filter { it.speechMs >= MIN_TURN_MS }
        if (turns.isEmpty()) return emptyList()
        val before = FocusSkip(0, turns.first().startMs - LEAD_IN_MS)
        val between = turns.zipWithNext { a, b -> FocusSkip(a.endMs + TAIL_MS, b.startMs - LEAD_IN_MS) }
        return (listOf(before) + between).filter { it.endMs!! - it.startMs >= MIN_SKIP_MS } +
            FocusSkip(turns.last().endMs + TAIL_MS, null)
    }

    /**
     * Everyone's share of the talking, most first. Speakers with one name are one person: the diarizer had split
     * them. [talkMs] by speaker id; ids without a name in [names] stay apart.
     */
    fun shares(talkMs: Map<String, Long>, names: Map<String, String>): List<TalkShare> {
        val total = talkMs.values.sum().coerceAtLeast(1)
        return talkMs.entries.groupBy { (id, _) -> names[id] ?: "\u0000$id" }.values.map { parts ->
            val ms = parts.sumOf { it.value }
            TalkShare(parts.map { it.key }.toSet(), names[parts.first().key], ms, ms.toFloat() / total)
        }.sortedByDescending { it.talkMs }
    }

    private data class Turn(val startMs: Long, val endMs: Long, val speechMs: Long)
}
