/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.video

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * An audiogram (S4-04): the clip's sound as AAC under a drawn picture as H.264, in an MP4, with Android's own
 * encoders. The waveform shows the whole clip, so its PCM is put aside ([write]) before the first frame is drawn
 * ([render]).
 */
class AudiogramWriter(
    private val out: File,
    private val rate: Int,
    private val channels: Int,
    private val frames: Long,
    private val scene: AudiogramScene,
) : AutoCloseable {
    private val aside = File(out.path + ".pcm")
    private val pcm = RandomAccessFile(aside, "rw").apply { setLength(0) }
    private val levels = ClipLevels(BARS, frames * channels)
    private var samples = 0L

    /** The next interleaved samples, as they will sound. */
    fun write(x: ShortArray) {
        levels.add(x)
        val bytes = ByteBuffer.allocate(x.size * 2).order(ByteOrder.nativeOrder())
        bytes.asShortBuffer().put(x)
        pcm.write(bytes.array())
        samples += x.size
    }

    /** Draws and encodes; [onProgress] 0–1, and may throw to stop. */
    fun render(onProgress: (Float) -> Unit) {
        pcm.seek(0)
        val lengthUs = samples / channels * US_PER_S / rate
        val (encoder, format) = videoEncoder()
        val painter = AudiogramPainter(format.getInteger(MediaFormat.KEY_WIDTH), scene, levels.bars())
        Mp4File(out, tracks = 2).use { mp4 ->
            TrackEncoder(MediaCodec.createEncoderByType(AAC), audioFormat(), mp4).use { audio ->
                TrackEncoder(encoder, format, mp4).use { video ->
                    encode(Sound(audio), Picture(video, painter), lengthUs, onProgress)
                    mp4.finish()
                }
            }
        }
    }

    private fun encode(sound: Sound, picture: Picture, lengthUs: Long, onProgress: (Float) -> Unit) {
        val pictures = ((lengthUs * FPS + US_PER_S - 1) / US_PER_S).coerceAtLeast(1)
        for (i in 0 until pictures) {
            val at = i * US_PER_S / FPS
            // Both tracks side by side, so the file plays without jumping between them.
            while (sound.atUs < at + AHEAD_US && sound.more()) Unit
            picture.put(at, lengthUs)
            onProgress(i.toFloat() / pictures)
        }
        while (sound.more()) Unit
        sound.finish()
        picture.finish(pictures * US_PER_S / FPS)
    }

    /** The PCM put aside, on its way to the AAC encoder. */
    private inner class Sound(private val encoder: TrackEncoder) {
        private var done = 0L
        val atUs get() = done / channels * US_PER_S / rate

        fun more(): Boolean {
            if (done >= samples) return false
            encoder.input { codec, idx ->
                val buf = codec.getInputBuffer(idx)!!
                val most = minOf(buf.remaining() / 2L, samples - done, CHUNK_FRAMES * channels.toLong())
                val bytes = ByteArray((most / channels * channels * 2).toInt())
                pcm.readFully(bytes)
                buf.put(bytes)
                codec.queueInputBuffer(idx, 0, bytes.size, atUs, 0)
                done += bytes.size / 2
            }
            return true
        }

        fun finish() = encoder.finish(atUs)
    }

    /** The painter's pictures, on their way to the H.264 encoder. */
    private class Picture(private val encoder: TrackEncoder, private val painter: AudiogramPainter) {
        private val side = painter.side
        private val frame = YuvFrame(side, side)
        private val argb = IntArray(side * side)

        init {
            take(0 until side)
        }

        fun put(atUs: Long, lengthUs: Long) {
            painter.draw(atUs / US_PER_MS, atUs.toFloat() / lengthUs).forEach(::take)
            encoder.input { codec, idx ->
                val size = codec.getInputBuffer(idx)!!.capacity()
                val image = codec.getInputImage(idx) ?: throw IOException("the encoder takes no pictures")
                val planes = listOf(frame.y to side, frame.u to side / 2, frame.v to side / 2)
                image.planes.zip(planes) { to, (from, width) ->
                    YuvFrame.copyPlane(from, width, to.buffer, to.rowStride, to.pixelStride)
                }
                codec.queueInputBuffer(idx, 0, size, atUs, 0)
            }
        }

        fun finish(endUs: Long) = encoder.finish(endUs)

        private fun take(rows: IntRange) {
            val n = rows.last - rows.first + 1
            painter.bitmap.getPixels(argb, 0, side, 0, rows.first, side, n)
            frame.update(argb, rows.first, n)
        }
    }

    private fun audioFormat() = MediaFormat.createAudioFormat(AAC, rate, channels).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, if (channels == 2) STEREO_BPS else MONO_BPS)
    }

    /** The largest square this phone's encoder takes. */
    private fun videoEncoder(): Pair<MediaCodec, MediaFormat> {
        val known = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        return SIDES.firstNotNullOfOrNull { side ->
            val format = videoFormat(side)
            known.findEncoderForFormat(format)?.let { MediaCodec.createByCodecName(it) to format }
        } ?: throw IOException("no H.264 encoder")
    }

    private fun videoFormat(side: Int) = MediaFormat.createVideoFormat(AVC, side, side).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BPS)
        setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
    }

    override fun close() {
        pcm.close()
        aside.delete()
    }

    companion object {
        /** Longer audiograms take minutes to make and are too large to send. */
        const val MAX_MS = 10 * 60_000L
        const val FPS = 30
        private const val AAC = MediaFormat.MIMETYPE_AUDIO_AAC
        private const val AVC = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val BARS = 64
        private const val VIDEO_BPS = 2_500_000
        private const val MONO_BPS = 96_000
        private const val STEREO_BPS = 160_000
        private const val CHUNK_FRAMES = 1_024
        private const val AHEAD_US = 200_000L
        private const val US_PER_S = 1_000_000L
        private const val US_PER_MS = 1_000L
        private val SIDES = listOf(1_080, 720, 480)
    }
}

/** The loudness of a clip in [bars] equal parts (RMS), the loudest at 1. */
class ClipLevels(private val bars: Int, private val total: Long) {
    private val power = DoubleArray(bars)
    private val count = LongArray(bars)
    private var at = 0L

    fun add(x: ShortArray) {
        for (s in x) {
            val bar = (at++ * bars / total.coerceAtLeast(1)).toInt().coerceAtMost(bars - 1)
            power[bar] += s.toDouble() * s
            count[bar]++
        }
    }

    fun bars(): FloatArray {
        val rms = FloatArray(bars) { if (count[it] == 0L) 0f else sqrt(power[it] / count[it]).toFloat() }
        val most = rms.max().takeIf { it > 0 } ?: return rms
        return FloatArray(bars) { rms[it] / most }
    }
}
