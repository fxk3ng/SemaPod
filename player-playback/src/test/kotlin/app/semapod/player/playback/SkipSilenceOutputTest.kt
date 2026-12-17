/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.dsp.AnchoringAudioSink
import app.semapod.sema.dsp.EpisodeSound
import app.semapod.sema.dsp.GainSchedule
import app.semapod.sema.dsp.LoudnessProcessor
import app.semapod.sema.dsp.SeekFadeProcessor
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAudioTrack
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The service's audio sink end to end (S1-12c): DefaultAudioSink with our processors behind the anchoring sink,
 * fed speech-like bursts. What reaches the AudioTrack must stay audible when skip silence is switched on while
 * playing, and after it is switched off again.
 */
@RunWith(RobolectricTestRunner::class)
class SkipSilenceOutputTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Volatile private var phase = 0
    private val sums = DoubleArray(PHASES)
    private val counts = LongArray(PHASES)
    private val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _: AudioTrack, data: ByteArray, _ ->
        val b = ByteBuffer.wrap(data).order(ByteOrder.nativeOrder())
        while (b.remaining() >= 2) {
            val s = b.short.toDouble()
            sums[phase] += s * s
            counts[phase]++
        }
    }

    @Before
    fun setUp() = ShadowAudioTrack.addAudioDataListener(listener)

    @After
    fun tearDown() = ShadowAudioTrack.removeAudioDataListener(listener)

    private fun sink(withOurs: Boolean): AudioSink {
        val loudness = LoudnessProcessor({ EpisodeSound(gain = GainSchedule(longArrayOf(0), floatArrayOf(0f))) })
        val builder = DefaultAudioSink.Builder(context)
        if (withOurs) builder.setAudioProcessors(arrayOf<AudioProcessor>(loudness, SeekFadeProcessor()))
        val sink = builder.build()
        return if (withOurs) AnchoringAudioSink(sink, loudness) else sink
    }

    /** 20 ms of 16-bit stereo: a −20 dBFS tone mix for 600 ms of each second, then silence. */
    private fun chunk(index: Int): ByteBuffer {
        val frames = RATE / CHUNKS_PER_S
        val b = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val n = index * frames + i
            val t = n.toDouble() / RATE
            val on = (n % RATE) < RATE * 6 / 10
            val v = if (on) 3277 * (sin(2 * Math.PI * 220 * t) + 0.5 * sin(2 * Math.PI * 1300 * t)) / 1.5 else 0.0
            repeat(2) { b.putShort(v.toInt().toShort()) }
        }
        b.flip()
        return b
    }

    /**
     * A sink whose drain never ends loops inside Media3 and never returns, so the scenario runs on a daemon
     * and fails after [TIMEOUT_S] instead of hanging the build (Robolectric ignores `@Test(timeout)` here).
     */
    private fun scenario(withOurs: Boolean): List<Double> {
        val task = FutureTask { play(withOurs) }
        // The sink registers for audio capability changes, so its thread needs a Looper.
        val thread = HandlerThread("sink-scenario").apply { isDaemon = true }.also { it.start() }
        Handler(thread.looper).post(task)
        return try {
            task.get(TIMEOUT_S, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            throw AssertionError("the sink never finished draining (phase $phase)", e)
        }
    }

    private fun play(withOurs: Boolean): List<Double> {
        val sink = sink(withOurs)
        val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setChannelCount(2).setSampleRate(RATE)
            // Like an MP3 with gapless info: the sink's trimming processor goes active, ahead of ours.
            .setEncoderDelay(ENCODER_DELAY).setEncoderPadding(ENCODER_DELAY)
            .build()
        sink.configure(AudioSink.AudioSinkConfig.Builder(format).build())
        sink.play()
        for (k in 0 until 16 * CHUNKS_PER_S) {
            when (k) {
                4 * CHUNKS_PER_S -> {
                    sink.skipSilenceEnabled = true
                    phase = 1
                }

                10 * CHUNKS_PER_S -> {
                    sink.skipSilenceEnabled = false
                    phase = 2
                }
            }
            val buffer = chunk(k)
            var tries = 0
            while (!sink.handleBuffer(buffer, k * US_PER_CHUNK, 1)) {
                check(++tries < MAX_TRIES) { "sink stuck at chunk $k (phase $phase)" }
                Thread.sleep(1)
            }
        }
        sink.playToEndOfStream()
        val rms = (0 until PHASES).map { if (counts[it] == 0L) -1.0 else sqrt(sums[it] / counts[it]) }
        println("withOurs=$withOurs rms before/skip/after=$rms samples=${counts.toList()}")
        sink.reset()
        return rms
    }

    @Test
    fun mediaThreeAloneStaysAudible() {
        val (before, during, after) = scenario(withOurs = false)
        assertTrue("$before $during $after", during > before * 0.3 && after > before * 0.3)
    }

    @Test
    fun ourChainStaysAudible() {
        val (before, during, after) = scenario(withOurs = true)
        assertTrue("$before $during $after", during > before * 0.3 && after > before * 0.3)
    }

    private companion object {
        const val RATE = 48_000
        const val CHUNKS_PER_S = 50
        const val US_PER_CHUNK = 20_000L
        const val PHASES = 3
        const val MAX_TRIES = 2_000
        const val ENCODER_DELAY = 1_105

        const val TIMEOUT_S = 60L
    }
}
