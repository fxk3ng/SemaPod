/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.audio.Resampler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Real platform codecs (emulator/phone): decode → mono → 16 kHz → int16 on disk, and the timing through it. */
@RunWith(AndroidJUnit4::class)
class MediaCodecPcmStoreTest {
    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "pcm-test").apply {
        deleteRecursively()
        mkdirs()
    }

    @Test
    fun wavIsDecodedToSixteenKilohertzMonoWithExactTiming() = runTest {
        val wav = File(dir, "in.wav").apply { writeBytes(wav(signal(), RATE, channels = 2)) }
        val store = MediaCodecPcmStore(File(dir, "out")) { wav }
        val pcm = store.open(1)

        assertEquals(16_000, pcm.sampleRate)
        assertEquals(SECONDS * 1_000L, pcm.durationMs)
        val all = pcm.read(TimeRange(0, pcm.durationMs))
        assertEquals(SECONDS * 16_000, all.size)
        assertEquals(16_000, clickIndex(all)) // the click at 1.000 s stays at 1.000 s
        val level = 20 * log10(amplitude(all.copyOfRange(24_000, 40_000), 1_000.0))
        assertTrue("1 kHz level $level dB", abs(level - TONE_DB) < 0.05)

        // Second open reuses the stored file; a changed source re-decodes.
        val again = store.open(1)
        assertEquals(pcm.durationMs, again.durationMs)
        store.release(1)
        assertTrue(File(dir, "out").listFiles().orEmpty().isEmpty())
    }

    /** A decode in progress for one episode must not hold up another episode's open (2026-12-07). */
    @Test
    fun oneEpisodesDecodeDoesNotBlockAnother() = runBlocking {
        val wav = File(dir, "in2.wav").apply { writeBytes(wav(signal(), RATE, channels = 1)) }
        val stuck = CompletableDeferred<File?>()
        val store = MediaCodecPcmStore(File(dir, "out-locks")) { id -> if (id == 1L) stuck.await() else wav }
        val first = async(Dispatchers.IO) { store.open(1) } // waits inside its episode's lock
        val second = withTimeout(10_000) { store.open(2) }
        assertEquals(SECONDS * 1_000L, second.durationMs)
        first.cancel()
    }

    @Test
    fun aacIsDecodedAndItsTimingOffsetIsReported() = runTest {
        val m4a = File(dir, "in.m4a")
        encodeAac(signal(), m4a)
        val pcm = MediaCodecPcmStore(File(dir, "out-aac")) { m4a }.open(2)
        val all = pcm.read(TimeRange(0, pcm.durationMs))
        // A transform codec smears a click (pre-echo), so measure the lag by cross-correlating the whole decoded
        // signal against the reference resampled the same way.
        val reference = Resampler(RATE, 16_000).let { it.process(signal()) + it.flush() }
        val lag = (-MAX_LAG..MAX_LAG).maxBy { l -> correlation(all, reference, l) }
        val lagMs = lag / 16.0
        Log.i("PcmStoreTest", "AAC: duration ${pcm.durationMs} ms, lag vs source $lagMs ms")
        assertTrue("duration ${pcm.durationMs}", abs(pcm.durationMs - SECONDS * 1_000L) < 100)
        // Encoder priming (1024–2112 samples ≈ 21–44 ms at 48 kHz) may or may not be trimmed by the platform.
        assertTrue("lag $lagMs ms", abs(lagMs) <= 50)
    }

    /** −6 dBFS 1 kHz tone, silent from 0.9 to 1.1 s except a full-scale click at exactly 1.000 s. */
    private fun signal(): FloatArray = FloatArray(SECONDS * RATE) { n ->
        val t = n.toDouble() / RATE
        when {
            n == RATE -> 1f
            t in 0.9..1.1 -> 0f
            else -> (TONE * sin(2 * PI * 1_000 * t)).toFloat()
        }
    }

    /**
     * Searched inside the silent 0.9–1.1 s stretch only: band-limited to 7.5 kHz, a one-sample click at 48 kHz
     * peaks at ≈ 2 · 7.5/48 ≈ 0.31, below the 0.5 tone around it.
     */
    private fun clickIndex(x: FloatArray): Int = (14_600 until 17_400).maxBy { abs(x[it]) }

    private fun correlation(x: FloatArray, ref: FloatArray, lag: Int): Double {
        var acc = 0.0
        for (n in ref.indices) {
            val i = n + lag
            if (i in x.indices) acc += x[i] * ref[n]
        }
        return acc
    }

    private fun amplitude(y: FloatArray, f: Double): Double {
        var c = 0.0
        var s = 0.0
        y.forEachIndexed { n, v ->
            c += v * cos(2 * PI * f * n / 16_000)
            s += v * sin(2 * PI * f * n / 16_000)
        }
        return 2 * sqrt(c * c + s * s) / y.size
    }

    private fun wav(mono: FloatArray, rate: Int, channels: Int): ByteArray {
        val data = ByteBuffer.allocate(mono.size * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        mono.forEach { v -> repeat(channels) { data.putShort((v * 32_767).toInt().toShort()) } }
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + data.capacity())
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(rate)
            putInt(rate * channels * 2)
            putShort((channels * 2).toShort())
            putShort(16)
            put("data".toByteArray())
            putInt(data.capacity())
        }
        return header.array() + data.array()
    }

    private fun encodeAac(mono: FloatArray, out: File) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var pos = 0
        var inputDone = false
        val info = MediaCodec.BufferInfo()
        while (true) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val buf = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                    val n = minOf(buf.remaining() / 2, mono.size - pos)
                    for (k in 0 until n) buf.putShort((mono[pos + k] * 32_767).toInt().toShort())
                    val pts = pos * 1_000_000L / RATE
                    pos += n
                    inputDone = pos >= mono.size
                    codec.queueInputBuffer(i, 0, n * 2, pts, if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat)
                muxer.start()
            } else if (o >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                    muxer.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        codec.stop()
        codec.release()
        muxer.stop()
        muxer.release()
    }

    private companion object {
        const val RATE = 48_000
        const val SECONDS = 3
        const val TONE = 0.5 // −6.02 dBFS
        val TONE_DB = 20 * log10(TONE)
        const val MAX_LAG = 1_280 // ±80 ms at 16 kHz
    }
}
