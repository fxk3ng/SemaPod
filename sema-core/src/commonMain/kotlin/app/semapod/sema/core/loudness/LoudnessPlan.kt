/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.loudness

/** A stretch of one speaker's speech (from diarization or the publisher's speaker labels). */
data class Turn(val startMs: Long, val endMs: Long, val speaker: String)

/** Integrated loudness of one speaker over [seconds] of gated speech. */
data class SpeakerLevel(val lufs: Double, val seconds: Double)

/**
 * A gain over time: [timesMs] ascending, [gainsDb] the gain at each. Between two points the gain moves along a
 * raised cosine (hold where both are equal); before the first and after the last it holds.
 */
data class GainCurve(val timesMs: LongArray, val gainsDb: FloatArray) {
    init {
        require(timesMs.size == gainsDb.size)
    }

    override fun equals(other: Any?) =
        other is GainCurve && timesMs.contentEquals(other.timesMs) && gainsDb.contentEquals(other.gainsDb)

    override fun hashCode() = timesMs.contentHashCode() * HASH + gainsDb.contentHashCode()

    private companion object {
        const val HASH = 31
    }
}

/**
 * Per-speaker loudness alignment (PLAN S3-05). Each speaker is measured on the 400 ms gating blocks that lie wholly
 * inside their turns, and gets the gain that brings them to the target. A speaker with less than [MIN_SPEECH_S] of
 * gated speech (a short guest remark, a clip) gets the episode's gain instead: too little to measure reliably.
 *
 * Gain changes happen at turn boundaries, along a raised cosine of [rampMs]: in the pause between two turns when
 * it is long enough (ending where the next turn starts), else centred in the gap or overlap. Pauses hold the
 * previous gain, so breaths and room tone don't pump; stretches without speech longer than [LONG_GAP_MS] (music,
 * jingles) get the episode's gain.
 */
object LoudnessPlan {
    const val DEFAULT_TARGET_LUFS = -16.0
    const val DEFAULT_RAMP_MS = 100L
    const val MIN_SPEECH_S = 20.0
    const val MAX_BOOST_DB = 15.0
    const val MAX_CUT_DB = -15.0
    const val LONG_GAP_MS = 5_000L

    /**
     * Loudness per speaker, and of the whole episode (null for silence), from 100 ms steps ([Bs1770.Meter]). A step
     * belongs to a speaker when it lies inside one of their turns and in no other speaker's (crosstalk counts for
     * nobody); a block counts for a speaker when all four of its steps do.
     */
    fun measure(steps: DoubleArray, turns: List<Turn>): Pair<Map<String, SpeakerLevel>, Double?> {
        val blocks = (0..steps.size - Bs1770.STEPS_PER_BLOCK).map { Bs1770.block(steps, it) }
        val speakers = turns.map { it.speaker }.distinct()
        val owner = IntArray(steps.size) { NOBODY }
        turns.forEach { turn ->
            val who = speakers.indexOf(turn.speaker)
            val first = ((turn.startMs + Bs1770.STEP_MS - 1) / Bs1770.STEP_MS).toInt()
            val last = (turn.endMs / Bs1770.STEP_MS).toInt() - 1 // last step that ends inside the turn
            for (i in first..minOf(last, steps.lastIndex)) {
                owner[i] = if (owner[i] == NOBODY || owner[i] == who) who else CROSSTALK
            }
        }
        val perSpeaker = mutableMapOf<String, MutableList<Double>>()
        blocks.forEachIndexed { i, ms ->
            val who = owner[i]
            if (who >= 0 && (1 until Bs1770.STEPS_PER_BLOCK).all { owner[i + it] == who }) {
                perSpeaker.getOrPut(speakers[who]) { mutableListOf() } += ms
            }
        }
        val levels = perSpeaker.mapNotNull { (speaker, b) ->
            val gated = Bs1770.integrated(b) ?: return@mapNotNull null
            val kept = b.count { Bs1770.lufs(it) > maxOf(Bs1770.ABSOLUTE_GATE_LUFS, gated + Bs1770.RELATIVE_GATE_LU) }
            speaker to SpeakerLevel(gated, kept * Bs1770.STEP_MS / MS_PER_S)
        }.toMap()
        return levels to Bs1770.integrated(blocks)
    }

    /** The gain curve for [turns] that brings each speaker to [targetLufs]; empty when nothing was measurable. */
    fun curve(
        turns: List<Turn>,
        levels: Map<String, SpeakerLevel>,
        episodeLufs: Double?,
        targetLufs: Double = DEFAULT_TARGET_LUFS,
        rampMs: Long = DEFAULT_RAMP_MS,
    ): GainCurve {
        if (episodeLufs == null) return GainCurve(LongArray(0), FloatArray(0))
        val episodeGain = gainDb(null, episodeLufs, targetLufs)
        val segments = merged(
            turns.sortedBy { it.startMs }
                .map { Segment(it.startMs, it.endMs, gainDb(levels[it.speaker], episodeLufs, targetLufs)) },
        )
        val withGaps = buildList {
            segments.forEachIndexed { i, s ->
                val prev = segments.getOrNull(i - 1)
                if (prev != null &&
                    s.startMs - prev.endMs > LONG_GAP_MS
                ) {
                    add(Segment(prev.endMs, s.startMs, episodeGain))
                }
                add(s)
            }
        }
        val times = mutableListOf<Long>()
        val gains = mutableListOf<Float>()
        fun point(t: Long, g: Float) {
            if (times.isNotEmpty() && t <= times.last()) return
            times += t
            gains += g
        }
        point(0, withGaps.firstOrNull()?.gainDb ?: episodeGain)
        withGaps.zipWithNext { a, b ->
            if (a.gainDb == b.gainDb) return@zipWithNext
            val (from, to) = rampAt(a.endMs, b.startMs, rampMs)
            point(from, a.gainDb)
            point(to, b.gainDb)
        }
        return GainCurve(times.toLongArray(), gains.toFloatArray())
    }

    /** The gain for one speaker: their own when enough of them was measured, else the episode's. */
    fun gainDb(level: SpeakerLevel?, episodeLufs: Double, targetLufs: Double = DEFAULT_TARGET_LUFS): Float =
        gain(targetLufs - (level?.takeIf { it.seconds >= MIN_SPEECH_S }?.lufs ?: episodeLufs))

    private data class Segment(val startMs: Long, val endMs: Long, val gainDb: Float)

    /** Neighbouring turns with the same gain (one speaker talking on, two equally loud speakers) become one. */
    private fun merged(segments: List<Segment>): List<Segment> = segments.fold(mutableListOf()) { out, s ->
        val last = out.lastOrNull()
        if (last != null && last.gainDb == s.gainDb && s.startMs - last.endMs <= LONG_GAP_MS) {
            out[out.lastIndex] = last.copy(endMs = maxOf(last.endMs, s.endMs))
        } else {
            out += s
        }
        out
    }

    /** Where the ramp between a turn ending at [endMs] and the next starting at [nextMs] goes. */
    fun rampAt(endMs: Long, nextMs: Long, rampMs: Long): Pair<Long, Long> = if (nextMs - endMs >= rampMs) {
        nextMs - rampMs to nextMs
    } else {
        val mid = (endMs + nextMs) / 2
        maxOf(0, mid - rampMs / 2) to maxOf(0, mid - rampMs / 2) + rampMs
    }

    private fun gain(db: Double): Float = db.coerceIn(MAX_CUT_DB, MAX_BOOST_DB).toFloat()

    private const val NOBODY = -1
    private const val CROSSTALK = -2
    private const val MS_PER_S = 1_000.0
}
