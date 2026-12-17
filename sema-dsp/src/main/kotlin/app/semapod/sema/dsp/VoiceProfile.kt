/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

/**
 * How a voice is shaped on playback (PLAN S3-06). Every part is off at its default, so [NONE] is a bypass.
 * Levels are after the loudness alignment, so speech sits near [REFERENCE_DB] and one threshold fits every show.
 */
data class VoiceProfile(
    /** Level of this voice against the others, after everything else. */
    val trimDb: Double = 0.0,
    /** Corner of a 12 dB/octave high pass (rumble, plosives, proximity boom); 0 = off. */
    val highPassHz: Double = 0.0,
    /** Bell at [PRESENCE_HZ] (consonants, intelligibility). */
    val presenceDb: Double = 0.0,
    /** Most the de-esser takes out of the sibilant band; 0 = off. */
    val deEssDb: Double = 0.0,
    val compressor: Compressor? = null,
) {
    /** Both shapes on one voice (a speaker's own with the listener's mode): the stronger part wins, EQ adds up. */
    operator fun plus(other: VoiceProfile) = VoiceProfile(
        trimDb = trimDb + other.trimDb,
        highPassHz = maxOf(highPassHz, other.highPassHz),
        presenceDb = (presenceDb + other.presenceDb).coerceAtMost(MAX_PRESENCE_DB),
        deEssDb = maxOf(deEssDb, other.deEssDb),
        compressor = listOfNotNull(compressor, other.compressor).maxByOrNull { it.reductionDb(REFERENCE_DB) },
    )

    companion object {
        const val PRESENCE_HZ = 3_500.0
        const val PRESENCE_Q = 0.8
        const val MAX_PRESENCE_DB = 6.0

        /** RMS level of speech at the alignment's −16 LUFS, near enough for a threshold. */
        const val REFERENCE_DB = -16.0

        val NONE = VoiceProfile()

        /** "Voice boost": clearer and denser, for the street and the train. */
        val BOOST = VoiceProfile(
            highPassHz = 80.0,
            presenceDb = 2.5,
            compressor = Compressor.gentle(2.5),
        )

        /** "Night mode": little difference between quiet and loud, less bass through the wall. */
        val NIGHT = VoiceProfile(
            highPassHz = 100.0,
            presenceDb = 1.5,
            deEssDb = 6.0,
            compressor = Compressor(thresholdDb = -28.0, ratio = 4.0, kneeDb = 10.0, attackMs = 3.0, releaseMs = 200.0),
        )

        /** "Bad remote mic": a laptop or phone line; thin highs back, harshness and level jumps held. */
        val REMOTE_MIC = VoiceProfile(
            highPassHz = 110.0,
            presenceDb = 4.0,
            deEssDb = 8.0,
            compressor = Compressor.gentle(3.0),
        )
    }
}

/**
 * Static curve of a soft-knee compressor (Giannoulis, Massberg, Reiss, JAES 60(6), 2012). [makeupDb] undoes the
 * reduction at [VoiceProfile.REFERENCE_DB], so speech at the aligned level keeps its loudness, quieter speech comes
 * up and louder speech down.
 */
data class Compressor(
    val thresholdDb: Double,
    val ratio: Double,
    val kneeDb: Double,
    val attackMs: Double,
    val releaseMs: Double,
) {
    init {
        require(ratio >= 1 && kneeDb > 0 && attackMs > 0 && releaseMs > 0)
    }

    val makeupDb: Double get() = reductionDb(VoiceProfile.REFERENCE_DB)

    /** Gain reduction (≥ 0 dB) for a steady level. */
    fun reductionDb(levelDb: Double): Double {
        val over = levelDb - thresholdDb
        val slope = 1 - 1 / ratio
        return when {
            2 * over <= -kneeDb -> 0.0
            2 * over >= kneeDb -> slope * over
            else -> slope * (over + kneeDb / 2).let { it * it } / (2 * kneeDb)
        }
    }

    companion object {
        /** The one a listener sets by its [ratio] alone; null (off) at 1:1. */
        fun gentle(ratio: Double): Compressor? = if (ratio <= 1) {
            null
        } else {
            Compressor(thresholdDb = -26.0, ratio = ratio, kneeDb = 8.0, attackMs = 5.0, releaseMs = 120.0)
        }
    }
}

/** Which [profiles] entry holds from which media time on; before the first, none. [timesUs] ascends. */
class VoiceSchedule(val timesUs: LongArray, val profiles: List<VoiceProfile>) {
    init {
        require(timesUs.size == profiles.size)
    }

    fun at(timeUs: Long): VoiceProfile {
        val i = timesUs.binarySearch(timeUs)
        val at = if (i >= 0) i else -i - 2
        return if (at >= 0) profiles[at] else VoiceProfile.NONE
    }
}
