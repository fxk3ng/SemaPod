/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semapod.feature.clips.audio.PcmDecoder
import app.semapod.feature.clips.audio.WavWriter
import app.semapod.feature.clips.video.AudiogramLook
import app.semapod.feature.clips.video.AudiogramScene
import app.semapod.feature.clips.video.Caption
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.minutes

/**
 * S5-14 on the phone's own codecs: the 880 Hz middle of a 440/880/1320 Hz LAME file (CC0, made for the tests) cut
 * as MP3, WAV and Opus, decoded again and checked for length and tone.
 */
@RunWith(AndroidJUnit4::class)
class ClipExportDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val exporter = ClipExporter(context)
    private val meta = ClipExporter.Meta("880 Hz", "Tests", "Tones", "2.0–4.0 s", null)

    private fun source(): String {
        val f = File(context.cacheDir, "tones-vbr.mp3")
        javaClass.getResourceAsStream("/tones-vbr.mp3")!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f.toURI().toString()
    }

    private suspend fun decoded(file: File): Pair<Int, FloatArray> {
        val out = ArrayList<Float>()
        var rate = 0
        PcmDecoder(context, Uri.fromFile(file)).use { dec ->
            dec.read(0, 60_000_000) { pcm, n ->
                rate = dec.sampleRate
                for (i in 0 until n step dec.channels) out += pcm[i] / 32_768f
            }
        }
        return rate to out.toFloatArray()
    }

    /** The level of [hz] in the middle half. */
    private fun level(x: FloatArray, rate: Int, hz: Double): Double {
        val from = x.size / 4
        val n = x.size / 2
        var s = 0.0
        var c = 0.0
        for (i in 0 until n) {
            val t = 2 * PI * hz * (from + i) / rate
            s += x[from + i] * sin(t)
            c += x[from + i] * cos(t)
        }
        return 2 * sqrt(s * s + c * c) / n
    }

    private suspend fun check(format: ClipFormat, expectRate: Int, tolMs: Long) {
        val t0 = System.nanoTime()
        val file = exporter.export(source(), ClipCut(ClipRange(2_000, 4_000)), format, "test.${format.extension}", meta)
        val t1 = System.nanoTime()
        val (rate, x) = decoded(file)
        android.util.Log.i(
            "ClipTiming",
            "${format.name} export ${(t1 - t0) / 1_000_000} ms, decode back ${(System.nanoTime() - t1) / 1_000_000} ms",
        )
        assertEquals(format.name, expectRate, rate)
        val ms = x.size * 1_000L / rate
        assertTrue("${format.name} is $ms ms", ms in 2_000 - tolMs..2_000 + tolMs)
        val a880 = level(x, rate, 880.0)
        assertTrue("${format.name}: 880 Hz at $a880", a880 > 0.02)
        assertTrue("${format.name}: 440 Hz in the middle", level(x, rate, 440.0) < a880 / 100)
        assertTrue("${format.name}: 1320 Hz in the middle", level(x, rate, 1_320.0) < a880 / 100)
    }

    @Test
    fun wavIsTheStretchAtTheSourceRate() = runTest { check(ClipFormat.WAV, 44_100, 30) }

    @Test
    fun opusIsTheStretchAt48k() = runTest {
        check(ClipFormat.OPUS, 48_000, 40)
        val head = File(exporter.directory, "test.opus").readBytes().copyOf(64).toString(Charsets.ISO_8859_1)
        assertTrue("an Ogg Opus file", head.startsWith("OggS") && "OpusHead" in head)
    }

    @Test
    fun mp3IsTheStretchCopied() = runTest { check(ClipFormat.MP3, 44_100, 80) }

    @Test
    fun theFileOfAnMp3EpisodeCanBeCopied() = runTest { assertTrue(exporter.canCopyMp3(source())) }

    /** S4-03: with the stretch from 2.5 to 3.5 s left out, and 6 dB down as in the player. */
    @Test
    fun aStretchIsLeftOutAndTheSoundApplied() = runTest {
        val gain = app.semapod.sema.dsp.GainSchedule(longArrayOf(0), floatArrayOf(-6f))
        val sound = app.semapod.sema.dsp.SoundChoice(
            app.semapod.sema.dsp.EpisodeSound(gain = gain),
            evenLoudness = true,
            duckMusic = false,
            mode = app.semapod.sema.dsp.VoiceProfile.NONE,
        )
        val plain = ClipCut(ClipRange(2_000, 4_000), without = listOf(ClipRange(2_500, 3_500)))
        val (rate, x) = decoded(exporter.export(source(), plain, ClipFormat.WAV, "plain.wav", meta))
        val (_, y) = decoded(exporter.export(source(), plain.copy(sound = sound), ClipFormat.WAV, "six.wav", meta))
        assertEquals(1_000.0, x.size * 1_000.0 / rate, 20.0)
        assertEquals(x.size, y.size)
        assertEquals(0.501, level(y, rate, 880.0) / level(x, rate, 880.0), 0.01)
    }

    /** MP3 with a fade is encoded, and the fade is in it. */
    @Test
    fun anMp3ClipFades() = runTest {
        val cut = ClipCut(ClipRange(2_000, 4_000), ClipFades(inMs = 1_000))
        val (rate, x) = decoded(exporter.export(source(), cut, ClipFormat.MP3, "fade.mp3", meta))
        fun rms(from: Int) = sqrt((from until from + rate / 10).sumOf { (x[it] * x[it]).toDouble() })
        assertTrue(rms(rate / 10) < rms(x.size / 2 + rate / 4) / 4)
    }

    /** S4-04: 10 s of audiogram: both tracks, their length, the sound, and a picture that moves. */
    @Test
    fun anAudiogramHasPicturesAndTheSound() = runTest(timeout = 10.minutes) {
        val scene = AudiogramScene(
            title = "Tones",
            subtitle = "Tests",
            cover = null,
            look = AudiogramLook(Color.BLACK, Color.WHITE, Color.LTGRAY, Color.RED, Color.DKGRAY),
            captions = listOf(Caption(0, 1_000, "A caption"), Caption(1_000, 2_000, "Another")),
        )
        val wav = File(context.cacheDir, "long.wav")
        WavWriter(wav, 44_100, 1).use { w ->
            w.write(ShortArray(441_000) { (8_000 * sin(2 * PI * 880 * it / 44_100)).toInt().toShort() })
        }
        val t0 = System.nanoTime()
        var seen = 0L
        val cut = ClipCut(ClipRange(0, 10_000))
        val file = exporter.export(wav.toURI().toString(), cut, ClipFormat.VIDEO, "clip.mp4", meta, scene) {
            val s = (System.nanoTime() - t0) / 1_000_000_000
            if (s != seen) android.util.Log.i("ClipTiming", "VIDEO at ${(it * 100).toInt()} % after $s s")
            seen = s
        }
        android.util.Log.i(
            "ClipTiming",
            "VIDEO of 10 s in ${(System.nanoTime() - t0) / 1_000_000} ms, ${file.length()} bytes",
        )

        val (rate, x) = decoded(file)
        assertEquals(10_000.0, x.size * 1_000.0 / rate, 60.0)
        assertTrue(level(x, rate, 880.0) > 0.2)
        MediaMetadataRetriever().use { r ->
            r.setDataSource(file.path)
            fun of(key: Int) = r.extractMetadata(key)!!.toLong()
            assertEquals(
                of(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                of(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
            )
            assertEquals(10_000.0, of(MediaMetadataRetriever.METADATA_KEY_DURATION).toDouble(), 60.0)
            assertEquals(300L, of(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT))
            fun red(atMs: Long): Int {
                val b = r.getFrameAtTime(atMs * 1_000, MediaMetadataRetriever.OPTION_CLOSEST)!!
                return (0 until b.width).count { i ->
                    val c = b.getPixel(i, b.height * 500 / 1_080)
                    Color.red(c) > 180 && Color.green(c) < 70 && Color.blue(c) < 70
                }
            }
            val early = red(2_000)
            val late = red(8_000)
            assertTrue("red grows with time: $early, $late", early > 50 && late > 3 * early)
        }
        assertEquals(
            "nothing is left beside the clip",
            emptyList<String>(),
            exporter.directory.list()!!.filter {
                it.endsWith(".pcm")
            },
        )
    }
}
