/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.video

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** An MP4 file of [tracks] tracks. It can begin only when every track's format is known; samples wait until then. */
internal class Mp4File(file: File, private val tracks: Int) : AutoCloseable {
    private class Sample(val track: Int, val data: ByteBuffer, val info: MediaCodec.BufferInfo)

    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val waiting = mutableListOf<Sample>()
    private var added = 0

    fun addTrack(format: MediaFormat): Int {
        val track = muxer.addTrack(format)
        if (++added == tracks) {
            muxer.start()
            waiting.forEach { muxer.writeSampleData(it.track, it.data, it.info) }
            waiting.clear()
        }
        return track
    }

    fun write(track: Int, data: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (added == tracks) {
            muxer.writeSampleData(track, data, info)
            return
        }
        data.position(info.offset).limit(info.offset + info.size)
        val copy = ByteBuffer.allocateDirect(info.size).put(data).apply { flip() }
        waiting += Sample(
            track,
            copy,
            MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) },
        )
    }

    /** Writes the index; without it the file doesn't play. */
    fun finish() = muxer.stop()

    override fun close() = muxer.release()
}

/** One encoder writing one track of an [Mp4File]. */
internal class TrackEncoder(private val codec: MediaCodec, format: MediaFormat, private val out: Mp4File) :
    AutoCloseable {
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var ended = false

    init {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    /** Waits for a free input buffer and lets [fill] queue it. */
    fun input(fill: (MediaCodec, Int) -> Unit) {
        val since = System.nanoTime()
        while (true) {
            val idx = codec.dequeueInputBuffer(0)
            if (idx >= 0) {
                fill(codec, idx)
                drain(waitUs = 0)
                return
            }
            // Taking output is what frees input, as with the Opus encoder (S5-14).
            drain(waitUs = TIMEOUT_US)
            if (System.nanoTime() - since > STALL_NS) throw IOException("the encoder takes no input")
        }
    }

    /** Ends the track at [endUs] and writes what the encoder still holds. */
    fun finish(endUs: Long) {
        input { c, idx -> c.queueInputBuffer(idx, 0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM) }
        val since = System.nanoTime()
        while (!ended) {
            drain(waitUs = TIMEOUT_US)
            if (System.nanoTime() - since > STALL_NS) throw IOException("the encoder didn't finish")
        }
    }

    private fun drain(waitUs: Long) {
        var wait = waitUs
        while (!ended) {
            val idx = codec.dequeueOutputBuffer(info, wait)
            wait = 0
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> track = out.addTrack(codec.outputFormat)
                idx >= 0 -> take(idx)
                else -> return
            }
        }
    }

    private fun take(idx: Int) {
        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
        val last = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        if (!config && info.size > 0) out.write(track, codec.getOutputBuffer(idx)!!, info)
        codec.releaseOutputBuffer(idx, false)
        if (last) ended = true
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
    }

    private companion object {
        const val TIMEOUT_US = 2_000L
        const val STALL_NS = 5_000_000_000L
    }
}
