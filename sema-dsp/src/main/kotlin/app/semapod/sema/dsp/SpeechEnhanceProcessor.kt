/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.semapod.ai.api.EnhancerStream
import java.nio.ByteBuffer

/**
 * "Clean up speech" on playback (S3-06a, ADR-020): a [app.semapod.ai.api.SpeechEnhancer] stream (DeepFilterNet3)
 * on the episodes [enabled] names.
 *
 * - **When.** Decided per stream at each flush (a new item or a seek), from the media id in the stream metadata.
 *   An episode that isn't enabled passes straight through on the playback thread, with no latency. Switching the
 *   setting mid-episode takes effect at the next flush; the player glue seeks in place to apply it at once. A
 *   changed [limitDb] (the strength, read by [streams] when it opens) opens a new stream at the next flush.
 * - **Where.** Enabled episodes go through an [EnhanceWorker] thread; output appears as the worker delivers it
 *   (the AudioTrack's 2 s buffer covers the gaps), aligned to the input frame for frame.
 * - **Formats.** 16-bit or float PCM, mono or stereo (stereo plays as enhanced dual mono). Anything else, or no
 *   enhancer on this device ([streams] null), makes the processor inactive.
 *
 * Runs before [LoudnessProcessor], so loudness alignment and the limiter see the enhanced signal.
 */
@UnstableApi
class SpeechEnhanceProcessor(
    private val enabled: (mediaId: String?) -> Boolean,
    private val streams: () -> ((sampleRate: Int) -> EnhancerStream)?,
    private val limitDb: () -> Float = { 0f },
) : BaseAudioProcessor() {
    private var workerLimit = 0f
    private var channels = 0
    private var rate = 0
    private var float = false
    private var open: ((Int) -> EnhancerStream)? = null
    private var worker: EnhanceWorker? = null
    private var wet = false
    private var mediaId: String? = null
    private val pcmIn = PcmBlock()
    private val pcmOut = PcmBlock()
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val pcm = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val factory = streams()
        if (!pcm || inputAudioFormat.channelCount !in 1..2 || factory == null) return AudioProcessor.AudioFormat.NOT_SET
        if (inputAudioFormat.sampleRate != rate || inputAudioFormat.channelCount != channels) {
            worker?.close()
            worker = null
        }
        channels = inputAudioFormat.channelCount
        rate = inputAudioFormat.sampleRate
        float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        open = factory
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        mediaId = mediaIdOf(streamMetadata) ?: mediaId
        wet = enabled(mediaId)
        if (worker != null && limitDb() != workerLimit) {
            worker?.close() // the strength changed: a new stream
            worker = null
        }
        if (wet && worker == null) {
            workerLimit = limitDb()
            worker = open?.let { EnhanceWorker(it, rate, channels) }
        }
        worker?.flush()
        wet = wet && worker != null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val w = worker
        when {
            !inputBuffer.hasRemaining() -> Unit

            !wet || w == null -> replaceOutputBuffer(inputBuffer.remaining()).put(inputBuffer).flip()

            !w.accepts() -> Unit

            // the player keeps the input and offers it again
            else -> {
                val n = inputBuffer.remaining() / if (float) Float.SIZE_BYTES else Short.SIZE_BYTES
                pcmIn.read(inputBuffer, n, float)
                w.submit(pcmIn.ins.copyOf(n), n / channels)
            }
        }
    }

    override fun onQueueEndOfStream() {
        if (wet) worker?.finish()
    }

    override fun getOutput(): ByteBuffer {
        if (wet) {
            worker?.poll()?.let { samples ->
                pcmOut.ensure(samples.size)
                samples.copyInto(pcmOut.outs)
                val bytes = samples.size * if (float) Float.SIZE_BYTES else Short.SIZE_BYTES
                pcmOut.write(replaceOutputBuffer(bytes), samples.size, float)
            }
        }
        return super.getOutput()
    }

    override fun isEnded(): Boolean = super.isEnded() && (!wet || worker?.ended() != false)

    override fun onReset() {
        worker?.close()
        worker = null
        wet = false
        mediaId = null
        rate = 0
        channels = 0
    }

    private fun mediaIdOf(meta: AudioProcessor.StreamMetadata): String? {
        val uid =
            meta.periodUid?.takeIf { !meta.timeline.isEmpty && meta.timeline.getIndexOfPeriod(it) != C.INDEX_UNSET }
                ?: return null
        val index = meta.timeline.getPeriodByUid(uid, period).windowIndex
        return meta.timeline.getWindow(index, window).mediaItem.mediaId
    }
}
