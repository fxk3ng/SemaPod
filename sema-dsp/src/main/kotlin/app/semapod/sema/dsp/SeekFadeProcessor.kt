/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Fade-in after every flush (S3-02d): ad skips, seeks, the start of playback. Without it the new position starts
 * at whatever sample value it lands on, a step from silence that is heard as a click.
 *
 * Gain: raised cosine (half Hann), g[n] = ½·(1 − cos(π·n/N)) for n = 0 … N−1, then 1, with N = round(fs·T) frames
 * for the input sample rate fs and fade time T. Its slope is zero at both ends, so the gain curve adds no corner
 * of its own (a linear ramp's slope step at n = N is audible on low-frequency content). The same gain applies to
 * all channels of a frame.
 *
 * - **Placement:** DefaultAudioSink runs custom processors before silence skipping and Sonic, so T is in
 *   content time: at 2× the listener hears T/2.
 * - **Formats:** 16-bit PCM (what the MP3/AAC decoders deliver) and float PCM. Anything else turns the processor
 *   inactive rather than failing playback.
 * - **Audio thread:** the ramp table is built in [onConfigure]. Processing only reads it and allocates nothing
 *   beyond Media3's reused output buffer. A pure gain has no recursion, so denormals cannot build up.
 */
// Media3 marks the AudioProcessor API unstable; carrying the marker makes every user opt in (re-check on bumps).
@UnstableApi
class SeekFadeProcessor(private val fadeMs: Int = DEFAULT_FADE_MS) : BaseAudioProcessor() {
    private var ramp = FloatArray(0)

    /** Frames of the current ramp already applied; at [ramp].size the processor passes audio through. */
    private var done = 0

    init {
        require(fadeMs in MIN_FADE_MS..MAX_FADE_MS) { "fade $fadeMs ms outside $MIN_FADE_MS…$MAX_FADE_MS ms" }
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            return AudioFormat.NOT_SET
        }
        val frames = (inputAudioFormat.sampleRate * fadeMs / MS_PER_S).roundToInt().coerceAtLeast(1)
        ramp = FloatArray(frames) { n -> (HALF * (1 - cos(PI * n / frames))).toFloat() }
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        done = 0
    }

    override fun onReset() {
        ramp = FloatArray(0)
        done = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val channels = inputAudioFormat.channelCount
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val frameBytes = channels * if (float) Float.SIZE_BYTES else Short.SIZE_BYTES
        while (done < ramp.size && inputBuffer.remaining() >= frameBytes) {
            val g = ramp[done++]
            repeat(channels) {
                if (float) {
                    out.putFloat(inputBuffer.getFloat() * g)
                } else {
                    out.putShort((inputBuffer.getShort() * g).roundToInt().toShort())
                }
            }
        }
        out.put(inputBuffer) // past the ramp: unchanged
        out.flip()
    }

    companion object {
        /** S3-02: 30–80 ms. 40 ms is short enough to keep the first syllable after the ad intelligible. */
        const val DEFAULT_FADE_MS = 40
        const val MIN_FADE_MS = 1
        const val MAX_FADE_MS = 500
        private const val MS_PER_S = 1_000.0
        private const val HALF = 0.5
    }
}
