/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import kotlin.math.pow

/** Listening-progress rules, kept free of Media3 so they're unit-testable (ADR-007). */
object ProgressPolicy {
    /**
     * Outros and credits: an episode counts as played once at most min(30 s, 2 % of its duration) is left. The cap
     * keeps a 3 h episode from being marked done 3.6 min early; the fraction keeps short clips from finishing early.
     * Reaching the end (STATE_ENDED) always counts.
     */
    const val COMPLETE_TAIL_MS = 30_000L
    const val COMPLETE_TAIL_FRACTION = 0.02

    /** Resume a little before where the listener stopped, to restore context. */
    const val RESUME_PREROLL_MS = 3_000L

    /** Positions this close to the start aren't worth remembering as "in progress". */
    const val MIN_PROGRESS_MS = 5_000L

    fun isComplete(positionMs: Long, durationMs: Long?): Boolean {
        if (durationMs == null || durationMs <= 0) return false
        val tailMs = minOf(COMPLETE_TAIL_MS, (durationMs * COMPLETE_TAIL_FRACTION).toLong())
        return positionMs >= durationMs - tailMs
    }

    /** Where to start an episode given its saved state: from 0 when finished or barely started. */
    fun resumePositionMs(savedPositionMs: Long?, completed: Boolean): Long = when {
        savedPositionMs == null || completed || savedPositionMs < MIN_PROGRESS_MS -> 0L
        else -> (savedPositionMs - RESUME_PREROLL_MS).coerceAtLeast(0L)
    }
}

/** Sleep timer modes as the UI and the session exchange them. */
sealed interface SleepTimer {
    data object Off : SleepTimer

    /**
     * Pause at wall-clock [endsAtMs] (elapsedRealtime base), after a fade over the last [SleepFade.FADE_MS].
     * [lengthMs]: how long it was set for, so a shake can start it over (S5-09); 0 when unknown (from extras).
     */
    data class At(val endsAtMs: Long, val lengthMs: Long = 0) : SleepTimer

    /** Pause when the current episode ends. */
    data object EndOfEpisode : SleepTimer
}

/**
 * Fade-out before a timed sleep stop. Linear in dB (0 → [FLOOR_DB]) over [FADE_MS], which sounds even, unlike a
 * linear-amplitude ramp that seems to drop off a cliff at the end. Returned values are linear amplitude for
 * `Player.volume`.
 */
object SleepFade {
    const val FADE_MS = 10_000L
    const val FLOOR_DB = -40.0

    fun gain(remainingMs: Long): Float = when {
        remainingMs >= FADE_MS -> 1f
        remainingMs <= 0 -> 0f
        else -> 10.0.pow(FLOOR_DB * (1.0 - remainingMs.toDouble() / FADE_MS) / DB_PER_DECADE).toFloat()
    }

    private const val DB_PER_DECADE = 20.0
}

/** Queue edits on episode-id lists; the head is the episode playing now. */
object QueueOps {
    /** Plays [id] now: it moves to the head, the rest keeps its order. */
    fun playNow(queue: List<Long>, id: Long): List<Long> = listOf(id) + queue.filter { it != id }

    /** Appends [id] unless it's already queued. */
    fun enqueue(queue: List<Long>, id: Long): List<Long> = if (id in queue) queue else queue + id

    /** S5-16: plays [ids] (a playlist) now, in their order; the rest of the queue follows them. */
    fun playAll(queue: List<Long>, ids: List<Long>): List<Long> {
        val list = ids.distinct()
        return list + queue.filter { it !in list }
    }

    /** S5-16: appends those of [ids] that aren't queued yet, in their order. */
    fun enqueueAll(queue: List<Long>, ids: List<Long>): List<Long> = queue + ids.distinct().filter { it !in queue }

    /** Puts [id] right after the current episode. */
    fun playNext(queue: List<Long>, id: Long): List<Long> {
        val rest = queue.filter { it != id }
        return if (rest.isEmpty()) listOf(id) else listOf(rest.first(), id) + rest.drop(1)
    }
}
