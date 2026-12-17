/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.loudness

/** From [startMs] on [speaker] talks; null: nobody (music, a long pause). */
data class VoiceChange(val startMs: Long, val speaker: String?)

/**
 * Who talks when, for the player's per-speaker sound (PLAN S3-06). A change lies [LEAD_MS] before the next turn,
 * so the cross-fade is over when the first word starts, but never before the turn ahead has ended; where turns
 * overlap it lies in the middle of the overlap, like the loudness ramps ([LoudnessPlan.rampAt]).
 */
object VoicePlan {
    const val LEAD_MS = 40L

    fun changes(turns: List<Turn>): List<VoiceChange> {
        val out = mutableListOf<VoiceChange>()
        fun change(at: Long, speaker: String?) {
            // A turn inside another one can ask for a time that has passed: the later voice counts.
            while (out.isNotEmpty() && at <= out.last().startMs) out.removeAt(out.lastIndex)
            if (out.isEmpty() || out.last().speaker != speaker) out += VoiceChange(maxOf(0, at), speaker)
        }
        var end: Long? = null
        turns.sortedBy { it.startMs }.forEach { turn ->
            val before = end
            if (before != null && turn.startMs - before > LoudnessPlan.LONG_GAP_MS) change(before, null)
            val at = when {
                before == null -> turn.startMs - LEAD_MS
                turn.startMs >= before -> maxOf(before, turn.startMs - LEAD_MS)
                else -> (before + turn.startMs) / 2
            }
            change(at, turn.speaker)
            end = maxOf(before ?: 0, turn.endMs)
        }
        end?.let { change(it, null) }
        return out
    }
}
