/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.audio

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import app.semapod.feature.clips.ClipEdit
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

/**
 * An Ogg Opus file from 48 kHz 16-bit PCM (S5-14): Android's own Opus encoder (API 29+) and MediaMuxer's Ogg
 * output. [MONO_BITRATE] / [STEREO_BITRATE] keep speech and music beds clean; clips are short, size hardly matters.
 */
class OpusWriter(file: File, requestedChannels: Int) : AutoCloseable {
    /** Stereo when the phone's encoder takes it, else mono (the caller downmixes, see [Pcm]). */
    val channels: Int = if (requestedChannels >= 2 && supports(2)) 2 else 1
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var frames = 0L

    /** The encoder's end-of-stream buffer came out (it can come during any drain after the end was queued). */
    private var ended = false

    init {
        codec.configure(format(channels), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    /** Encodes the first [n] interleaved samples of [pcm] (48 kHz, [channels] channels). */
    fun write(pcm: ShortArray, n: Int = pcm.size) {
        var at = 0
        var since = System.nanoTime()
        while (at < n) {
            val idx = codec.dequeueInputBuffer(0)
            if (idx >= 0) {
                since = System.nanoTime()
                val buf = codec.getInputBuffer(idx)!!.order(ByteOrder.nativeOrder())
                val take = minOf(n - at, buf.remaining() / 2) / channels * channels
                buf.asShortBuffer().put(pcm, at, take)
                codec.queueInputBuffer(idx, 0, take * 2, frames * US_PER_S / RATE, 0)
                frames += take / channels
                at += take
            } else if (System.nanoTime() - since > STALL_NS) {
                throw IOException("the Opus encoder takes no input")
            }
            // No free input: wait on output, which is what frees input. Waiting on input instead left the
            // encoder stuck on full output slots (S5-14 on the Pixel: slower than real time).
            drain(endOfStream = false, wait = idx < 0)
        }
    }

    /** Ends the stream and closes the file. */
    override fun close() {
        try {
            var queued = false
            while (!queued) {
                val idx = codec.dequeueInputBuffer(TIMEOUT_US)
                if (idx >= 0) {
                    codec.queueInputBuffer(idx, 0, 0, frames * US_PER_S / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    queued = true
                }
                drain(endOfStream = false)
            }
            drain(endOfStream = true)
            if (track >= 0) muxer.stop()
        } finally {
            runCatching { codec.stop() }
            codec.release()
            muxer.release()
        }
    }

    /** Takes what the encoder has made; [wait] for the first output when there is nothing else to do. */
    private fun drain(endOfStream: Boolean, wait: Boolean = false) {
        val since = System.nanoTime()
        var first = true
        while (!ended) {
            val idx = codec.dequeueOutputBuffer(info, if (endOfStream || (wait && first)) TIMEOUT_US else 0)
            first = false
            if (endOfStream && System.nanoTime() - since > STALL_NS) throw IOException("the Opus encoder didn't finish")
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return

                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                }

                idx >= 0 -> take(idx)
            }
        }
    }

    /** Writes output buffer [idx] to the file (not the codec's config) and notes the end of the stream. */
    private fun take(idx: Int) {
        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
        if (!config && info.size > 0 && track >= 0) muxer.writeSampleData(track, codec.getOutputBuffer(idx)!!, info)
        codec.releaseOutputBuffer(idx, false)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
    }

    companion object {
        const val RATE = 48_000
        const val MONO_BITRATE = ClipEdit.OPUS_MONO_BPS.toInt()
        const val STEREO_BITRATE = ClipEdit.OPUS_STEREO_BPS.toInt()
        private const val TIMEOUT_US = 2_000L
        private const val STALL_NS = 5_000_000_000L
        private const val INPUT_BYTES = 64 * 1024
        private const val US_PER_S = 1_000_000L

        private fun format(channels: Int) =
            MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, RATE, channels).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, if (channels == 2) STEREO_BITRATE else MONO_BITRATE)
                // Big input buffers: the encoder takes many 20 ms frames per buffer, and every buffer is a round trip.
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, INPUT_BYTES)
            }

        private fun supports(channels: Int) =
            MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format(channels)) != null

        /** Whether this phone can write Opus at all. */
        fun available(): Boolean = supports(1)
    }
}
