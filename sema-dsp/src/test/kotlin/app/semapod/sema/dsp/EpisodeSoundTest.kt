/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** S3-06 in the player's processor: voices by media time, the listener's mode, music taken down behind it all. */
@UnstableApi
class EpisodeSoundTest {
    private val fs = 48_000

    private fun sine(hz: Double, rmsDb: Double, seconds: Int) = FloatArray(fs * seconds) {
        (sqrt(2.0) * 10.0.pow(rmsDb / 20) * sin(2 * PI * hz * it / fs)).toFloat()
    }

    /** [signal] through [p] in 10 ms buffers; [before] runs ahead of each one with its time in ms. */
    private fun run(p: LoudnessProcessor, signal: FloatArray, before: (Int) -> Unit = {}): FloatArray {
        p.configure(AudioProcessor.AudioFormat(fs, 1, C.ENCODING_PCM_FLOAT))
        p.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(0).build())
        val out = ArrayList<Float>(signal.size)
        signal.asList().chunked(fs / 100).forEachIndexed { i, chunk ->
            before(i * 10)
            val buf = ByteBuffer.allocateDirect(chunk.size * 4).order(ByteOrder.nativeOrder())
            chunk.forEach(buf::putFloat)
            buf.flip()
            p.queueInput(buf)
            p.output.let { o -> while (o.hasRemaining()) out += o.getFloat() }
        }
        return out.toFloatArray()
    }

    /** RMS over the second half of second [s]. */
    private fun FloatArray.db(s: Int): Double {
        val from = fs * s + fs / 2
        return Decibels.ofPower(
            (from until from + fs / 2 - fs / 100).sumOf {
                this[it].toDouble() * this[it]
            } / (fs / 2),
        )
    }

    @Test
    fun eachSpeakerGetsTheirOwnProfileInTheirTurns() {
        val voices = VoiceSchedule(
            longArrayOf(0, 1_000_000, 2_000_000),
            listOf(VoiceProfile.NONE, VoiceProfile(trimDb = 4.0), VoiceProfile.NONE),
        )
        val x = sine(1_000.0, -23.0, 3)
        val y = run(LoudnessProcessor({ EpisodeSound(voices = voices) }), x)
        assertEquals(x.db(0), y.db(0), 0.05)
        assertEquals(x.db(1) + 4, y.db(1), 0.05)
        assertEquals(x.db(2), y.db(2), 0.05)
    }

    @Test
    fun nightModeBringsQuietAndLoudSpeechTogetherUnderTheCeiling() {
        val x = sine(1_000.0, -30.0, 1) + sine(1_000.0, -8.0, 1)
        val p = LoudnessProcessor({ null }).apply { mode = VoiceProfile.NIGHT }
        val y = run(p, x)
        assertEquals(22.0, x.db(1) - x.db(0), 0.05)
        assertTrue("${y.db(0)} ${y.db(1)}", y.db(1) - y.db(0) < 9.0)
        assertTrue(y.all { abs(it) <= 10f.pow(-1f / 20) + 1e-4f })
    }

    @Test
    fun musicIsTakenDownBehindTheCompressorOnlyWhenAsked() {
        val music = GainSchedule(longArrayOf(0, 1_000_000, 1_400_000), floatArrayOf(0f, 0f, -8f))
        val x = sine(1_000.0, -16.0, 3)
        val y = run(
            LoudnessProcessor({ EpisodeSound(music = music) }).apply {
                duckMusic = true
                mode = VoiceProfile.NIGHT
            },
            x,
        )
        assertEquals(-8.0, y.db(2) - y.db(0), 0.1)
        val plain = run(LoudnessProcessor({ EpisodeSound(music = music) }), x)
        assertEquals(x.db(2), plain.db(2), 0.05)
    }

    @Test
    fun aChangeWhilePlayingIsHeardWithoutASeek() {
        var sound: EpisodeSound? = null
        val x = sine(1_000.0, -23.0, 4)
        val y = run(LoudnessProcessor({ sound }), x) { ms ->
            if (ms == 500) {
                sound = EpisodeSound(voices = VoiceSchedule(longArrayOf(0), listOf(VoiceProfile(trimDb = -6.0))))
            }
        }
        assertEquals(x.db(0), y.db(0), 0.05)
        assertEquals(x.db(3) - 6, y.db(3), 0.05)
    }

    @Test
    fun theOriginalPlaysAtTheEpisodesOneGainWithNothingElse() {
        val sound = EpisodeSound(
            gain = GainSchedule(longArrayOf(0), floatArrayOf(9f)),
            voices = VoiceSchedule(longArrayOf(0), listOf(VoiceProfile(trimDb = 3.0))),
            music = GainSchedule(longArrayOf(0), floatArrayOf(-8f)),
            plainDb = 4f,
        )
        val x = sine(1_000.0, -30.0, 2)
        val p = LoudnessProcessor({ sound }).apply {
            original = true
            duckMusic = true
            mode = VoiceProfile.NIGHT
        }
        assertEquals(x.db(1) + 4, run(p, x).db(1), 0.05)
        p.enabled = false
        assertEquals(x.db(1), run(p, x).db(1), 0.05)
    }
}
