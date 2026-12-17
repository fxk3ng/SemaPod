/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import kotlin.math.exp

/**
 * One [VoiceProfile] at work: high pass → presence bell → de-esser → compressor with make-up → trim.
 *
 * **De-esser.** With B the band pass at [SIBILANCE_HZ] (0 dB, zero phase at its centre), H = 1 + (g − 1)·B is a
 * parametric cut of depth g at that frequency, and exactly the dry signal at g = 1; B·x is the detector's signal as
 * well. Sibilance is judged by the band's share of the whole power, which doesn't depend on how loud someone talks:
 * a vowel leaves 20 dB and more between the two, an "s" puts most of its power there. From [SIBILANCE_SHARE_DB] on
 * every dB of share takes one out of the band, up to the profile's limit.
 *
 * **Compressor.** Feed-forward, level = mean square over [LEVEL_MS], static curve in dB, then the reduction through a
 * one-pole with separate attack and release (the "smooth branching" detector of the paper at [Compressor]).
 *
 * **Control rate.** Detectors integrate every frame; levels are turned into gains every [CONTROL] frames (0.33 ms at
 * 48 kHz, an order below the fastest attack) and the gains run linearly in between, so `log10` and `pow` don't cost
 * per sample. Detection is linked: all channels get one gain, so the stereo image stays.
 *
 * Nothing here allocates after construction. All state is per stream: [reset] on a flush.
 */
internal class VoiceChain(private val channels: Int, private val fs: Int) {
    private val highPass = BiquadFilter(channels)
    private val presence = BiquadFilter(channels)
    private val sibilance = BiquadFilter(channels)
    private var compressor: Compressor? = null
    private var deEssDb = 0.0
    private var outDb = 0.0

    private val level = LevelMeter(LEVEL_MS, fs)
    private val whole = LevelMeter(SIBILANCE_MS, fs)
    private val band = LevelMeter(SIBILANCE_MS, fs)
    private val essAttack = pole(DE_ESS_ATTACK_MS)
    private val essRelease = pole(DE_ESS_RELEASE_MS)
    private var attack = 0.0
    private var release = 0.0

    private var reductionDb = 0.0
    private var essDb = 0.0
    private val gain = Ramp()
    private val cut = Ramp()
    private var sinceControl = 0

    var profile: VoiceProfile = VoiceProfile.NONE
        private set

    /** The compressor's present reduction in dB (tests, meters). */
    val compressionDb: Double get() = reductionDb

    /** The de-esser's present cut in dB. */
    val deEssingDb: Double get() = essDb

    /** Takes on [p] from silence. Parts whose frequency lies too close to this rate's Nyquist stay off. */
    fun configure(p: VoiceProfile) {
        profile = p
        highPass.set(p.highPassHz.takeIf { it > 0 }?.let { Biquad.highPass(it, fs) })
        presence.set(
            p.presenceDb.takeIf { it != 0.0 && fits(VoiceProfile.PRESENCE_HZ) }
                ?.let { Biquad.peaking(VoiceProfile.PRESENCE_HZ, fs, VoiceProfile.PRESENCE_Q, it) },
        )
        deEssDb = if (fits(SIBILANCE_HZ)) p.deEssDb else 0.0
        if (deEssDb > 0) sibilance.set(Biquad.bandPass(SIBILANCE_HZ, fs, SIBILANCE_Q))
        compressor = p.compressor?.also {
            attack = pole(it.attackMs)
            release = pole(it.releaseMs)
        }
        outDb = p.trimDb + (p.compressor?.makeupDb ?: 0.0)
        reset()
    }

    fun reset() {
        highPass.reset()
        presence.reset()
        sibilance.reset()
        level.reset()
        whole.reset()
        band.reset()
        // Start as if at the reference level: no burst of make-up gain before the detector has settled.
        reductionDb = compressor?.makeupDb ?: 0.0
        essDb = 0.0
        sinceControl = 0
        gain.jump(Decibels.toAmplitude(outDb - reductionDb))
        cut.jump(1.0)
    }

    /** One frame from [x] at [from] (interleaved) into [y] at [to]. */
    fun frame(x: FloatArray, from: Int, y: FloatArray, to: Int) {
        val g = gain.next()
        val k = cut.next() - 1
        var all = 0.0
        var sib = 0.0
        var out = 0.0
        for (c in 0 until channels) {
            var v = presence.process(highPass.process(x[from + c].toDouble(), c), c)
            if (deEssDb > 0) {
                val b = sibilance.process(v, c)
                all += v * v
                sib += b * b
                v += k * b
            }
            out += v * v
            y[to + c] = (v * g).toFloat()
        }
        if (deEssDb > 0) {
            whole.add(all / channels)
            band.add(sib / channels)
        }
        if (compressor != null) level.add(out / channels)
        if (++sinceControl == CONTROL) control()
    }

    private fun control() {
        sinceControl = 0
        val comp = compressor
        if (comp != null) {
            val wanted = comp.reductionDb(level.db())
            reductionDb += (wanted - reductionDb) * (if (wanted > reductionDb) attack else release)
            gain.to(Decibels.toAmplitude(outDb - reductionDb))
        }
        if (deEssDb > 0) {
            val audible = whole.db() > SIBILANCE_FLOOR_DB
            val wanted = if (audible) (band.db() - whole.db() - SIBILANCE_SHARE_DB).coerceIn(0.0, deEssDb) else 0.0
            essDb += (wanted - essDb) * (if (wanted > essDb) essAttack else essRelease)
            cut.to(Decibels.toAmplitude(-essDb))
        }
    }

    /** Once per buffer. */
    fun flushDenormals() {
        highPass.flushDenormals()
        presence.flushDenormals()
        sibilance.flushDenormals()
    }

    private fun fits(hz: Double) = hz < fs * HIGHEST_SHARE

    /** One-pole coefficient per control step for a time constant (63 %) of [ms]. */
    private fun pole(ms: Double) = 1 - exp(-CONTROL / (fs * ms / MS_PER_S))

    /** A gain moving linearly to its next value within one control step. */
    private class Ramp {
        private var now = 1.0
        private var step = 0.0

        fun jump(value: Double) {
            now = value
            step = 0.0
        }

        fun to(value: Double) {
            step = (value - now) / CONTROL
        }

        fun next(): Double {
            now += step
            return now
        }
    }

    /** One-pole mean square; its floor keeps the logarithm finite and the state out of the denormal range. */
    private class LevelMeter(ms: Double, fs: Int) {
        private val a = 1 - exp(-1.0 / (fs * ms / MS_PER_S))
        private var power = FLOOR

        fun add(square: Double) {
            power += (square + FLOOR - power) * a
        }

        fun db() = Decibels.ofPower(power)

        fun reset() {
            power = FLOOR
        }
    }

    companion object {
        const val CONTROL = 16
        const val LEVEL_MS = 10.0
        const val SIBILANCE_HZ = 6_500.0
        const val SIBILANCE_Q = 0.9
        const val SIBILANCE_SHARE_DB = -8.0
        const val SIBILANCE_MS = 3.0
        const val SIBILANCE_FLOOR_DB = -50.0
        const val DE_ESS_ATTACK_MS = 1.0
        const val DE_ESS_RELEASE_MS = 40.0

        /** Bands above this share of the rate are left out: too close to Nyquist for the bell's shape. */
        private const val HIGHEST_SHARE = 0.42
        private const val FLOOR = 1e-12
        private const val MS_PER_S = 1_000.0
    }
}

/**
 * Two [VoiceChain]s and the way from one profile to the next: the new one starts beside the old and takes over
 * along a raised cosine of [FADE_MS]. Both carry the same voice, so the weights add up to 1 (equal gain).
 * A change that arrives during a fade waits for its end.
 */
internal class VoiceShaper(private val channels: Int, fs: Int) {
    private val fade = FloatArray((fs * FADE_MS / MS_PER_S).toInt().coerceAtLeast(1)) { i ->
        (HALF * (1 - kotlin.math.cos(Math.PI * i / (fs * FADE_MS / MS_PER_S)))).toFloat()
    }
    private var now = VoiceChain(channels, fs)
    private var next = VoiceChain(channels, fs)
    private val wet = FloatArray(channels)
    private var fadeAt = IDLE
    private var fresh = true

    /** Whether the present chain changes the signal at all. */
    private val active get() = fadeAt != IDLE || now.profile != VoiceProfile.NONE

    fun reset() {
        fadeAt = IDLE
        fresh = true
    }

    /** The profile from here on; called every few frames, so an unchanged one costs a comparison. */
    fun use(profile: VoiceProfile) {
        if (fresh) {
            fresh = false
            now.configure(profile)
        } else if (fadeAt == IDLE && now.profile !== profile && now.profile != profile) {
            next.configure(profile)
            fadeAt = 0
        }
    }

    /** Shapes one interleaved frame of [x] at [at] in place. */
    fun frame(x: FloatArray, at: Int) {
        if (!active) return
        if (fadeAt == IDLE) {
            now.frame(x, at, x, at)
            return
        }
        next.frame(x, at, wet, 0)
        now.frame(x, at, x, at)
        val w = fade[fadeAt]
        for (c in 0 until channels) x[at + c] += (wet[c] - x[at + c]) * w
        if (++fadeAt == fade.size) {
            now = next.also { next = now }
            fadeAt = IDLE
        }
    }

    fun flushDenormals() {
        now.flushDenormals()
        next.flushDenormals()
    }

    companion object {
        const val FADE_MS = 30.0
        private const val IDLE = -1
        private const val HALF = 0.5
        private const val MS_PER_S = 1_000.0
    }
}
