/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import app.semapod.feature.clips.PcmReader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.nio.ByteOrder

/**
 * Decodes stretches of an episode file to 16-bit PCM at its own rate and channel count (S5-14), with Android's
 * decoders (MediaExtractor + MediaCodec). One instance reads many stretches: each [read] seeks and flushes.
 */
class PcmDecoder(context: Context, uri: Uri) : PcmReader {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()

    /** Known after the first decoded buffer; the track's declared values until then. */
    override var sampleRate: Int
        private set
    override var channels: Int
        private set

    init {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw IOException("no audio track")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
    }

    /**
     * Decodes [fromUs] until [untilUs] and hands the PCM to [sink] in pieces: interleaved samples and how many of
     * them are valid. Samples before [fromUs] (the seek lands on the frame before) are dropped.
     */
    override suspend fun read(fromUs: Long, untilUs: Long, sink: (ShortArray, Int) -> Unit) {
        // Early: after a flush the decoder's first frame comes out damaged or not at all (S5-14 on the Pixel: a WAV
        // cut started 35 ms late). Samples before fromUs are dropped by their timestamps.
        extractor.seekTo((fromUs - PREROLL_US).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        codec.flush()
        var inputDone = false
        var lastOutput = System.nanoTime()
        while (true) {
            currentCoroutineContext().ensureActive()
            var fed = false
            while (!inputDone) {
                val step = feed(untilUs) ?: break
                fed = true
                inputDone = step
            }
            // Wait for output only when no input could be given: waiting every round held decoding to about
            // real time on the Pixel (S5-14: 0.8 s to decode 2 s of WAV).
            val idx = codec.dequeueOutputBuffer(info, if (fed) 0 else TIMEOUT_US)
            if (idx >= 0) {
                lastOutput = System.nanoTime()
            } else if (System.nanoTime() - lastOutput > STALL_NS) {
                throw IOException("the decoder stopped (input done: $inputDone)")
            }
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    sampleRate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }

                idx >= 0 -> {
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val pts = info.presentationTimeUs
                    if (info.size > 0) emit(idx, pts, fromUs, untilUs, sink)
                    codec.releaseOutputBuffer(idx, false)
                    val frames = info.size / (2 * channels)
                    if (eos || pts + frames * US_PER_S / sampleRate >= untilUs) return
                }
            }
        }
    }

    /**
     * Queues one input sample if the codec has room right now: null when it hasn't, true when input is done (past
     * [untilUs] or the end of the file).
     */
    private fun feed(untilUs: Long): Boolean? {
        val idx = codec.dequeueInputBuffer(0)
        if (idx < 0) return null
        val buf = codec.getInputBuffer(idx)!!
        val n = extractor.readSampleData(buf, 0)
        val time = extractor.sampleTime
        return if (n < 0 || time > untilUs + LOOKAHEAD_US) {
            codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            true
        } else {
            codec.queueInputBuffer(idx, 0, n, time, 0)
            extractor.advance()
            false
        }
    }

    private fun emit(idx: Int, pts: Long, fromUs: Long, untilUs: Long, sink: (ShortArray, Int) -> Unit) {
        val out = codec.getOutputBuffer(idx)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
        val total = out.remaining() / channels
        val skip = ((fromUs - pts) * sampleRate / US_PER_S).coerceIn(0, total.toLong()).toInt()
        val keep = ((untilUs - pts) * sampleRate / US_PER_S).coerceIn(0, total.toLong()).toInt()
        if (keep <= skip) return
        val samples = ShortArray((keep - skip) * channels)
        out.position(skip * channels)
        out.get(samples)
        sink(samples, samples.size)
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
    }

    private companion object {
        const val TIMEOUT_US = 2_000L
        const val PREROLL_US = 250_000L

        /** No decoded output for this long: something is wrong, not slow. */
        const val STALL_NS = 5_000_000_000L
        const val US_PER_S = 1_000_000L

        /** Input is read this far past the end: decoders hold back a frame or two. */
        const val LOOKAHEAD_US = 500_000L
    }
}
