/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What the player does to an episode, for doing the same elsewhere (a clip's preview and export, S4-02/03). */
data class SoundChoice(
    val episode: EpisodeSound?,
    val evenLoudness: Boolean,
    val duckMusic: Boolean,
    val mode: VoiceProfile,
) {
    /** Whether any of it changes the sound. */
    val audible: Boolean
        get() = mode != VoiceProfile.NONE || (evenLoudness && episode?.gain != null) ||
            (duckMusic && episode?.music != null) || episode?.voices != null
}

/** Sets this processor to [choice]. The episode's schedules come from whoever made the processor. */
@UnstableApi
fun LoudnessProcessor.choose(choice: SoundChoice?) {
    enabled = choice?.evenLoudness == true
    duckMusic = choice?.duckMusic == true
    mode = choice?.mode ?: VoiceProfile.NONE
}

/**
 * The player's [LoudnessProcessor] over one stretch of decoded 16-bit PCM, off the audio thread (S4-03). What comes
 * out is as long as what went in and not late: the processor's latency is dropped at the start and its tail added by
 * [finish].
 */
@UnstableApi
class OfflineSound(choice: SoundChoice, private val channels: Int, rate: Int, startUs: Long) {
    private val processor = LoudnessProcessor({ choice.episode }).apply { choose(choice) }
    private var drop: Int

    init {
        processor.configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(startUs).build())
        drop = processor.latencyFrames * channels
    }

    fun process(pcm: ShortArray, n: Int = pcm.size): ShortArray {
        if (n == 0) return ShortArray(0)
        val input = ByteBuffer.allocateDirect(n * Short.SIZE_BYTES).order(ByteOrder.nativeOrder())
        input.asShortBuffer().put(pcm, 0, n)
        processor.queueInput(input)
        return output()
    }

    /** The last [LoudnessProcessor.latencyFrames] frames; nothing may follow. */
    fun finish(): ShortArray {
        processor.queueEndOfStream()
        return output()
    }

    private fun output(): ShortArray {
        val out = processor.output.order(ByteOrder.nativeOrder()).asShortBuffer()
        val skip = minOf(drop, out.remaining())
        drop -= skip
        out.position(out.position() + skip)
        return ShortArray(out.remaining()).also(out::get)
    }
}
