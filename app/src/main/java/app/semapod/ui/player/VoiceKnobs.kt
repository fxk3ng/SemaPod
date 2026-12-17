/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber") // a table of ranges and steps

package app.semapod.ui.player

import androidx.annotation.StringRes
import app.semapod.R
import app.semapod.sema.data.playback.SpeakerSoundEntity
import app.semapod.sema.dsp.VoiceProfile
import java.util.Locale
import kotlin.math.roundToInt

/** What a listener can turn (S3-06's profile), with its range, step and unit. */
internal enum class VoiceKnob(
    @StringRes val label: Int,
    val range: ClosedFloatingPointRange<Float>,
    private val step: Float,
    val get: (SpeakerSoundEntity) -> Float,
    val set: (SpeakerSoundEntity, Float) -> SpeakerSoundEntity,
    private val format: (Float) -> String?,
) {
    TRIM(R.string.voices_trim, -6f..6f, 0.5f, { it.trimDb }, { s, v -> s.copy(trimDb = v) }, { "%+.1f dB".of(it) }),
    PRESENCE(
        R.string.voices_presence,
        0f..6f,
        0.5f,
        { it.presenceDb },
        { s, v -> s.copy(presenceDb = v) },
        { v -> "%+.1f dB".of(v).takeIf { v > 0 } },
    ),
    HIGH_PASS(
        R.string.voices_high_pass,
        0f..200f,
        10f,
        { it.highPassHz },
        { s, v -> s.copy(highPassHz = v) },
        { v -> "%.0f Hz".of(v).takeIf { v > 0 } },
    ),
    DE_ESS(
        R.string.voices_de_ess,
        0f..12f,
        1f,
        { it.deEssDb },
        { s, v -> s.copy(deEssDb = v) },
        { v -> "−%.0f dB".of(v).takeIf { v > 0 } },
    ),
    COMPRESSOR(
        R.string.voices_compressor,
        1f..4f,
        0.5f,
        { it.ratio },
        { s, v -> s.copy(ratio = v) },
        { v -> "%.1f : 1".of(v).takeIf { v > 1 } },
    ),
    ;

    fun snap(v: Float): Float = ((v / step).roundToInt() * step).coerceIn(range)

    /** Null: off. */
    fun text(v: Float): String? = format(v)
}

/** Starting points; the trim is the listener's own in each. */
internal enum class VoicePreset(@StringRes val label: Int, private val profile: VoiceProfile) {
    UNCHANGED(R.string.voices_unchanged, VoiceProfile.NONE),
    REMOTE_MIC(R.string.voices_remote_mic, VoiceProfile.REMOTE_MIC),
    ;

    fun on(s: SpeakerSoundEntity) = s.copy(
        highPassHz = profile.highPassHz.toFloat(),
        presenceDb = profile.presenceDb.toFloat(),
        deEssDb = profile.deEssDb.toFloat(),
        ratio = profile.compressor?.ratio?.toFloat() ?: 1f,
    )

    fun matches(s: SpeakerSoundEntity) = on(s) == s
}

/** Formatted the way the phone writes numbers. */
internal fun String.of(v: Float) = format(Locale.getDefault(), v)
