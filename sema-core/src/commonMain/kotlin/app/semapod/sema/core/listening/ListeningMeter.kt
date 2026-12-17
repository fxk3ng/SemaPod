/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.listening

/**
 * One stretch of listening to one episode (S4-08): from [startMs] to [endMs] by the clock, short pauses included.
 * The rest is the episode's own time, so [heardMs] + [savedMs] is how much of it went by.
 */
data class Stretch(
    val episodeId: Long,
    val startMs: Long,
    val endMs: Long,
    /** Time the player really played. */
    val heardMs: Long,
    /** Saved by a higher speed; negative when played slower. */
    val speedMs: Long = 0,
    val silenceMs: Long = 0,
    val adMs: Long = 0,
) {
    val savedMs: Long get() = speedMs + silenceMs + adMs
}

/** What the player did between two looks at it: [tookMs] of real time, [advancedMs] further in the episode. */
data class Played(val tookMs: Long, val advancedMs: Long, val speed: Float, val skipsSilence: Boolean)

/** Adds up [Played] pieces into the current [Stretch]. A pause of [gapMs] or another episode begins a new one. */
class ListeningMeter(private val gapMs: Long = GAP_MS) {
    private var stretch: Stretch? = null
    private var speedMs = 0.0

    /** Net over the stretch: a reported position is early at times and late at others. */
    private var silenceMs = 0.0

    /** The stretch so far, or null before anything was heard. */
    val current: Stretch?
        get() = stretch?.copy(speedMs = speedMs.toLong(), silenceMs = silenceMs.toLong().coerceAtLeast(0))

    /** [nowMs]: the clock at the end of [played]. */
    fun heard(episodeId: Long, nowMs: Long, played: Played) {
        if (played.tookMs <= 0) return
        val s = open(episodeId, nowMs - played.tookMs)
        val expected = played.tookMs * played.speed.toDouble()
        speedMs += expected - played.tookMs
        if (played.skipsSilence) silenceMs += played.advancedMs - expected
        stretch = s.copy(endMs = maxOf(nowMs, s.startMs), heardMs = s.heardMs + played.tookMs)
    }

    /** An ad was jumped over, or with a negative [ms] played after all. */
    fun adSkipped(episodeId: Long, nowMs: Long, ms: Long) {
        val s = open(episodeId, nowMs)
        stretch = s.copy(adMs = s.adMs + ms)
    }

    private fun open(episodeId: Long, fromMs: Long): Stretch {
        // A clock set back would make a stretch that ends before it starts: that is a new one, too.
        val going = stretch?.takeIf {
            it.episodeId == episodeId && fromMs - it.endMs < gapMs && fromMs >= it.startMs
        }
        if (going != null) return going
        speedMs = 0.0
        silenceMs = 0.0
        return Stretch(episodeId, fromMs, fromMs, heardMs = 0)
    }

    companion object {
        /** A door bell is a pause, a lunch is not. */
        const val GAP_MS = 5 * 60_000L
    }
}
