/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import app.semapod.sema.core.loudness.Bs1770
import app.semapod.sema.core.loudness.LoudnessPlan
import app.semapod.sema.core.loudness.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** PLAN S3-05's offline checks: speakers 12 dB apart end ≤ 1 LU apart, no clicks, ceiling −1 dBTP. */
@UnstableApi
class LoudnessProcessorTest {
    /** Mono or stereo float PCM through the processor in 10 ms buffers, end of stream included; returns channel 0. */
    private fun process(
        p: LoudnessProcessor,
        signal: FloatArray,
        fs: Int,
        channels: Int = 2,
        metaUs: Long = 0,
    ): FloatArray {
        p.configure(AudioProcessor.AudioFormat(fs, channels, C.ENCODING_PCM_FLOAT))
        p.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(metaUs).build())
        val out = ArrayList<Float>(signal.size)
        fun drain() {
            val o = p.output
            while (o.remaining() >= 4 * channels) {
                out += o.getFloat()
                repeat(channels - 1) { o.getFloat() }
            }
        }
        signal.asList().chunked(fs / 100).forEach { chunk ->
            val buf = ByteBuffer.allocateDirect(chunk.size * channels * 4).order(ByteOrder.nativeOrder())
            chunk.forEach { x -> repeat(channels) { buf.putFloat(x) } }
            buf.flip()
            p.queueInput(buf)
            drain()
        }
        p.queueEndOfStream()
        drain()
        return out.toFloatArray().copyOfRange(p.latencyFrames, signal.size + p.latencyFrames)
    }

    private fun lufs(signal: FloatArray, fs: Int, turns: List<Turn>): Map<String, Double> {
        val meter = Bs1770.Meter(fs).apply { add(signal) }
        return LoudnessPlan.measure(meter.subBlocks(), turns).first.mapValues { it.value.lufs }
    }

    @Test
    fun speakers12DbApartComeOutWithin1LuOfEachOtherAndOfTheTarget() {
        // Analysis on 16 kHz mono (the PCM store), playback at 48 kHz stereo, as on the phone.
        val (analysis, turns) = Speakers.signal(16_000)
        val levels = LoudnessPlan.measure(Bs1770.Meter(16_000).apply { add(analysis) }.subBlocks(), turns)
        val curve = LoudnessPlan.curve(turns, levels.first, levels.second, targetLufs = -16.0)
        val schedule = GainSchedule(LongArray(curve.timesMs.size) { curve.timesMs[it] * 1_000 }, curve.gainsDb)

        val (playback, _) = Speakers.signal(48_000)
        val before = lufs(playback, 48_000, turns)
        assertEquals(12.0, before.getValue("A") - before.getValue("B"), 0.2)
        val after = lufs(process(LoudnessProcessor({ EpisodeSound(gain = schedule) }), playback, 48_000), 48_000, turns)
        assertTrue("$after", abs(after.getValue("A") - after.getValue("B")) <= 1.0)
        after.values.forEach { assertEquals(-16.0, it, 1.0) }
    }

    @Test
    fun gainRampsMakeNoClicks() {
        // 200 Hz at −20 dBFS, the gain going 0 → +12 → 0 dB in 100 ms raised-cosine ramps.
        val fs = 48_000
        val a = 0.1f
        val f = 200.0
        val signal = FloatArray(fs * 2) { (a * sin(2 * PI * f * it / fs)).toFloat() }
        val schedule =
            GainSchedule(longArrayOf(0, 500_000, 600_000, 1_200_000, 1_300_000), floatArrayOf(0f, 0f, 12f, 12f, 0f))
        val out = process(LoudnessProcessor({ EpisodeSound(gain = schedule) }), signal, fs, channels = 1)
        // A pure sine's largest step is A·2·sin(π·f/fs); with the gain at most +12 dB, plus 2 % for the ramp slope.
        val bound = a * 10.0.pow(12.0 / 20) * 2 * sin(PI * f / fs) * 1.02
        val worst = (1 until out.size).maxOf { abs(out[it] - out[it - 1]) }
        assertTrue("step $worst > $bound", worst <= bound)
        assertEquals(a * 10.0.pow(12.0 / 20), out.copyOfRange(fs * 8 / 10, fs).maxOf { abs(it) }.toDouble(), 0.002)
    }

    @Test
    fun theLimiterHoldsMinus1DbtpOnInterSamplePeaks() {
        // fs/4 at 45° phase: every sample sits at 0.707 of the true peak, the case a sample-peak limiter misses.
        val fs = 48_000
        listOf(fs / 4.0 to PI / 4, 997.0 to 0.0).forEach { (f, phase) ->
            val signal = FloatArray(fs) { (0.9 * sin(2 * PI * f * it / fs + phase)).toFloat() }
            val p = LoudnessProcessor({ EpisodeSound(gain = GainSchedule(longArrayOf(0), floatArrayOf(6f))) })
            val out = process(p, signal, fs, channels = 1)
            val tp = 20 * log10(TruePeak.of(out.copyOfRange(fs / 10, out.size)))
            assertTrue("$f Hz: $tp dBTP", tp <= -1.0 + 0.1)
            assertTrue(p.limitedFrames > 0)
        }
    }

    /** Media3's pipeline repeats queueEndOfStream while it drains (S1-12c): one tail, then the processor ends. */
    @Test
    fun aRepeatedEndOfStreamEmitsTheTailOnceAndEnds() {
        val p = LoudnessProcessor({ null })
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        p.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(0).build())
        val buf = ByteBuffer.allocateDirect(480 * 2 * 4).order(ByteOrder.nativeOrder())
        repeat(480 * 2) { buf.putFloat(0.25f) }
        buf.flip()
        p.queueInput(buf)
        var frames = p.output.remaining() / 8
        repeat(3) {
            p.queueEndOfStream()
            frames += p.output.remaining() / 8
        }
        assertEquals(480 + p.latencyFrames, frames)
        assertTrue(p.isEnded)
    }

    @Test
    fun belowTheCeilingWithoutAScheduleTheSignalPassesUnchanged() {
        val fs = 44_100
        val signal = FloatArray(fs) { (0.5 * sin(2 * PI * 440 * it / fs)).toFloat() }
        val p = LoudnessProcessor({ null })
        val out = process(p, signal, fs)
        assertEquals(0, p.limitedFrames)
        signal.indices.forEach { assertEquals(signal[it], out[it], 1e-6f) }
    }

    @Test
    fun theAnchorPlacesTheScheduleInMediaTime() {
        val fs = 48_000
        val schedule = GainSchedule(longArrayOf(10_000_000, 10_100_000), floatArrayOf(0f, -6f)) // −6 dB from 10.1 s
        val p = LoudnessProcessor({ EpisodeSound(gain = schedule) })
        val ones = FloatArray(fs / 10) { 0.5f }
        // After a seek the sink anchors at 10.2 s: already past the step.
        p.configure(AudioProcessor.AudioFormat(fs, 1, C.ENCODING_PCM_FLOAT))
        p.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(0).build())
        p.anchor(10_200_000)
        val buf = ByteBuffer.allocateDirect(ones.size * 4).order(ByteOrder.nativeOrder())
        ones.forEach { buf.putFloat(it) }
        buf.flip()
        p.queueInput(buf)
        val o = p.output
        o.position(o.limit() - 4)
        assertEquals(0.5f * 10.0.pow(-6.0 / 20).toFloat(), o.getFloat(), 1e-4f)
    }
}

/** Speech-like material: partials with a 3 Hz syllable envelope; A and B alternate 5 s turns, B 12 dB lower. */
internal object Speakers {
    fun signal(fs: Int): Pair<FloatArray, List<Turn>> {
        val turns = (0 until 16).map { k -> Turn(k * 5_300L, k * 5_300L + 5_000, if (k % 2 == 0) "A" else "B") }
        val out = FloatArray(((turns.last().endMs + 300) * fs / 1_000).toInt())
        turns.forEach { t ->
            val a = if (t.speaker == "A") 0.5 else 0.5 * 10.0.pow(-12.0 / 20)
            for (n in (t.startMs * fs / 1_000).toInt() until (t.endMs * fs / 1_000).toInt()) {
                val s = n.toDouble() / fs
                val v = sin(2 * PI * 180 * s) + 0.6 * sin(2 * PI * 540 * s) + 0.4 * sin(2 * PI * 1_250 * s) +
                    0.25 * sin(2 * PI * 2_900 * s)
                out[n] = (a * (0.6 + 0.4 * sin(2 * PI * 3 * s)) * v / 2.25).toFloat()
            }
        }
        return out to turns
    }
}

/** Reference true peak: 16× windowed-sinc interpolation (64 zero crossings each side). */
internal object TruePeak {
    fun of(x: FloatArray): Double {
        var peak = 0.0
        val half = 64
        for (n in half until x.size - half) {
            for (q in 0 until 16) {
                val t = q / 16.0
                var acc = 0.0
                for (k in -half + 1..half) {
                    val d = k - t
                    val sinc = if (d == 0.0) 1.0 else sin(PI * d) / (PI * d)
                    val w = 0.5 + 0.5 * cos(PI * d / half)
                    acc += x[n + k] * sinc * w
                }
                peak = maxOf(peak, abs(acc))
            }
        }
        return peak
    }
}
