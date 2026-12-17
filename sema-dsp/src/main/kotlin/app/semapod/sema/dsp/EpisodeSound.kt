/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp

/**
 * A gain over media time (S3-05): [timesUs] ascending, [gainsDb] the gain at each point. Between two points the
 * gain follows a raised cosine, g = g0 + (g1 − g0)·½(1 − cos(π·u)), u ∈ [0, 1] (a hold where both are equal);
 * before the first point and after the last it holds.
 */
class GainSchedule(val timesUs: LongArray, val gainsDb: FloatArray) {
    init {
        require(timesUs.size == gainsDb.size && timesUs.isNotEmpty())
    }
}

/** What the analysis and the listener settled for one episode; each part is null when there is none. */
class EpisodeSound(
    /** S3-05: brings the speakers (or the whole episode) to the target loudness. */
    val gain: GainSchedule? = null,
    /** S3-06: how each speaker's voice is shaped. */
    val voices: VoiceSchedule? = null,
    /** S3-06: music without speech taken down. */
    val music: GainSchedule? = null,
    /** S3-07: one gain for the whole episode, for hearing the original at the same loudness ([LoudnessProcessor]). */
    val plainDb: Float = 0f,
)

/**
 * A [GainSchedule] at work on the audio thread: its dB value at each frame through a one-pole smoother of [SMOOTH_MS],
 * so that switching it on or off, or a new schedule, glides. After [reset] it starts at the target.
 */
internal class ScheduledGain {
    private var schedule: GainSchedule? = null
    private var cursor = 0
    private var smooth = 1f
    private var gainDb = 0f
    private var snap = true
    private var linearDb = Float.NaN
    private var linear = 1f

    fun configure(rate: Int) {
        smooth = (1 - exp(-1.0 / (rate * SMOOTH_MS / MS_PER_S))).toFloat()
    }

    fun reset() {
        cursor = 0
        snap = true
    }

    fun follow(next: GainSchedule?) {
        if (next === schedule) return
        schedule = next
        cursor = 0
    }

    /** The linear gain at [timeUs]: the schedule's when [on] (0 dB without one), else [offDb]. */
    fun next(timeUs: Long, on: Boolean, offDb: Float = 0f): Float {
        val target = if (on) scheduled(timeUs) else offDb
        gainDb = if (snap) target else gainDb + (target - gainDb) * smooth
        snap = false
        // The smoother settles on exact floats, so a steady gain costs no `pow` per frame.
        if (gainDb != linearDb) {
            linearDb = gainDb
            linear = Decibels.toAmplitude(gainDb.toDouble()).toFloat()
        }
        return linear
    }

    private fun scheduled(timeUs: Long): Float {
        val s = schedule ?: return 0f
        val t = s.timesUs
        // The cursor only moves forward between flushes; a backwards step (never in practice) rescans.
        if (cursor > 0 && timeUs < t[cursor]) cursor = 0
        while (cursor + 1 < t.size && t[cursor + 1] <= timeUs) cursor++
        val g0 = s.gainsDb[cursor]
        val g1 = s.gainsDb.getOrElse(cursor + 1) { g0 }
        val ramping = g0 != g1 && timeUs > t[cursor]
        val u = if (ramping) (timeUs - t[cursor]).toDouble() / (t[cursor + 1] - t[cursor]) else 0.0
        return (g0 + (g1 - g0) * HALF * (1 - cos(PI * u))).toFloat()
    }

    companion object {
        const val SMOOTH_MS = 5.0
        private const val MS_PER_S = 1_000.0
        private const val HALF = 0.5
    }
}
