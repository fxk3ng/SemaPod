/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.audio

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import app.semapod.feature.clips.ClipRange
import app.semapod.sema.dsp.OfflineSound
import app.semapod.sema.dsp.SoundChoice

/**
 * One stretch of a clip on its way from the decoder to the encoder (S4-03): the player's [sound] if wanted, with the
 * gains of its place in the episode, and [EdgeFades.MIN_FADE_MS] of fade where it meets the next stretch (an ad was
 * cut out there), so the join doesn't click. The clip's own edges and fades are the sink's.
 */
@OptIn(UnstableApi::class)
class ClipStretch(
    range: ClipRange,
    rate: Int,
    channels: Int,
    sound: SoundChoice?,
    private val joinsBefore: Boolean,
    private val joinsAfter: Boolean,
) {
    private val shaped = sound?.let { OfflineSound(it, channels, rate, range.startMs * US_PER_MS) }
    private val channels = channels
    private val total = range.lengthMs * rate / MS_PER_S
    private val fades = EdgeFades(rate, channels, total)
    private var at = 0L

    fun process(pcm: ShortArray, n: Int): ShortArray =
        joined(shaped?.process(pcm, n) ?: if (n == pcm.size) pcm else pcm.copyOf(n))

    fun finish(): ShortArray = joined(shaped?.finish() ?: ShortArray(0))

    private fun joined(pcm: ShortArray): ShortArray {
        val frames = pcm.size / channels
        for (f in 0 until frames) {
            val early = at + f < total / 2
            if (if (early) !joinsBefore else !joinsAfter) continue
            val g = fades.gain(at + f)
            for (k in f * channels until (f + 1) * channels) pcm[k] = (pcm[k] * g).toInt().toShort()
        }
        at += frames
        return pcm
    }

    private companion object {
        const val US_PER_MS = 1_000L
        const val MS_PER_S = 1_000L
    }
}
