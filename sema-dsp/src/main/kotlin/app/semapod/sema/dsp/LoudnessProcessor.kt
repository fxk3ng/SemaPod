/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The episode's sound on playback (PLAN S3-05, S3-06), in this order: the loudness gain ([EpisodeSound.gain]), the
 * voice's shape ([VoiceChain]: the listener's [mode] together with the speaker's own profile), the music's gain
 * ([EpisodeSound.music]; behind the compressor, which would bring the music back up), and a true-peak limiter with a
 * ceiling of [ceilingDbtp].
 *
 * **Media time.** The schedule is indexed by media position, which an AudioProcessor isn't told directly. The
 * processor counts frames from an anchor: `positionOffsetUs` of [onFlush]'s stream metadata when a new stream
 * starts, and, after a seek (where DefaultAudioSink passes 0), the first buffer's presentation time handed in by
 * the sink through [anchor]. Custom processors run before silence skipping and Sonic, so frames are content time.
 * Which episode plays comes from the metadata's timeline and period ([sounds] is asked by media id, null when
 * the metadata names no item; it is asked again every [POLL_MS], so an analysis that finishes or a speaker's new
 * profile is heard without a seek).
 *
 * **Gain.** See [ScheduledGain]: switching [enabled] or a schedule arriving mid-stream glides instead of stepping.
 *
 * **Limiter.** Peak detection on a 4× oversampled estimate (polyphase windowed sinc, 12 taps per phase, the
 * structure of BS.1770-4 Annex 2), linked across channels. The required gain r = min(1, ceiling / peak) goes
 * through a sliding minimum over [ATTACK_MS] of look-ahead, then a box average of the same length: the attack is a
 * linear ramp that reaches r exactly at the peak. Releases follow a one-pole of [RELEASE_MS]. The audio is delayed
 * by the look-ahead plus the interpolator's group delay ([latencyFrames], ≈ 2.1 ms at 48 kHz). The delay line is
 * emptied on end of stream, once per stream (see [onQueueEndOfStream]).
 *
 * **Audio thread.** State is sized in [onConfigure]. Buffers move in and out as arrays through [PcmBlock] (bulk
 * transfers; its arrays grow once; a buffer view per call, and a few small objects when the voice's
 * profile changes, are the only allocations). The FIR has no feedback, and the
 * one-pole states are gains in (0, 1] or dB values that settle on exact floats, so denormals cannot build up.
 *
 * **Formats.** 16-bit and float PCM, any rate, any channel count; anything else turns the processor inactive.
 */
@UnstableApi
class LoudnessProcessor(
    private val sounds: (mediaId: String?) -> EpisodeSound?,
    ceilingDbtp: Float = DEFAULT_CEILING_DBTP,
) : BaseAudioProcessor() {
    /** Off: the gain glides to 0 dB; the limiter stays (it only acts on peaks above the ceiling). */
    @Volatile
    var enabled: Boolean = true

    /**
     * S3-07's A/B switch: plays the original, with the episode's one gain ([EpisodeSound.plainDb]) where the loudness
     * is [enabled]. Both sides are equally loud then, so the comparison isn't won by the louder one.
     */
    @Volatile
    var original: Boolean = false

    /** Whether [EpisodeSound.music] applies. */
    @Volatile
    var duckMusic: Boolean = false

    /** The listener's choice for every voice (voice boost, night mode), on top of a speaker's own profile. */
    @Volatile
    var mode: VoiceProfile = VoiceProfile.NONE

    private val ceiling = DB_TO_LINEAR.pow(ceilingDbtp / DB_PER_DECADE).toFloat()

    private var channels = 0
    private var rate = 0
    private var float = false

    // Media time.
    private var anchorUs = 0L
    private var frames = 0L
    private var mediaId: String? = null
    private var sound: EpisodeSound? = null
    private var pollFrames = 0
    private var sincePoll = 0
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    private val loudness = ScheduledGain()
    private val music = ScheduledGain()

    // The voice's shape, and what it was last put together from.
    private var shaper = VoiceShaper(1, 1)
    private var sinceVoice = 0
    private var lastMode = VoiceProfile.NONE
    private var lastVoice = VoiceProfile.NONE
    private var voice = VoiceProfile.NONE

    // Limiter: interpolator history, delay line, sliding minimum, box average, release.
    private var attack = 0
    private var latency = 0

    // TAPS frames × channels, a ring stored twice over (frame f at f and f + TAPS) so reads need no wrap.
    private var history = FloatArray(0)
    private var historyAt = 0
    private val frameMax = FloatArray(TAPS) // max |x| over the channels of each frame in [history]
    private val pcm = PcmBlock()
    private var outAt = 0
    private var delay = FloatArray(0) // (latency + 1) frames × channels, ring
    private var delayAt = 0
    private var dequeIdx = LongArray(0)
    private var dequeVal = FloatArray(0)
    private var dequeHead = 0
    private var dequeSize = 0
    private var box = FloatArray(0)
    private var boxAt = 0
    private var boxSum = 0.0
    private var release = 0f
    private var limiterGain = 1f
    private var lastRequired = 1f
    private var limited = 0L
    private var tailed = false

    /** Frames the output lags the input (limiter look-ahead + interpolator delay); 0 before configuration. */
    val latencyFrames: Int get() = latency

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount
        rate = inputAudioFormat.sampleRate
        float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        attack = (rate * ATTACK_MS / MS_PER_S).roundToInt().coerceAtLeast(1)
        latency = attack + INTERP_DELAY
        history = FloatArray(2 * TAPS * channels)
        delay = FloatArray((latency + 1) * channels)
        dequeIdx = LongArray(attack + 2)
        dequeVal = FloatArray(attack + 2)
        box = FloatArray(attack)
        release = (1 - exp(-1.0 / (rate * RELEASE_MS / MS_PER_S))).toFloat()
        loudness.configure(rate)
        music.configure(rate)
        shaper = VoiceShaper(channels, rate)
        pollFrames = (rate * POLL_MS / MS_PER_S).roundToInt()
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        anchorUs = streamMetadata.positionOffsetUs
        mediaId = mediaIdOf(streamMetadata)
        sound = sounds(mediaId)
        clearState()
    }

    /** The media time of the first frame after the last flush; ignored once frames have been processed. */
    fun anchor(mediaTimeUs: Long) {
        if (frames == 0L) anchorUs = mediaTimeUs
    }

    override fun onReset() {
        mediaId = null
        sound = null
        clearState()
    }

    private fun clearState() {
        frames = 0
        sincePoll = 0
        sinceVoice = 0
        followSound()
        loudness.reset()
        music.reset()
        shaper.reset()
        history.fill(0f)
        frameMax.fill(0f)
        historyAt = 0
        delay.fill(0f)
        delayAt = 0
        dequeHead = 0
        dequeSize = 0
        box.fill(1f)
        boxAt = 0
        boxSum = box.size.toDouble()
        limiterGain = 1f
        lastRequired = 1f
        limited = 0
        tailed = false
    }

    private fun mediaIdOf(meta: AudioProcessor.StreamMetadata): String? {
        val uid =
            meta.periodUid?.takeIf { !meta.timeline.isEmpty && meta.timeline.getIndexOfPeriod(it) != C.INDEX_UNSET }
                ?: return null
        val index = meta.timeline.getPeriodByUid(uid, period).windowIndex
        return meta.timeline.getWindow(index, window).mediaItem.mediaId
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = if (float) FLOAT_BYTES else SHORT_BYTES
        val count = inputBuffer.remaining() / (bytes * channels)
        if (count == 0) return
        val n = count * channels
        pcm.read(inputBuffer, n, float)
        val ins = pcm.ins
        outAt = 0
        var i = 0
        shaper.flushDenormals()
        repeat(count) {
            poll()
            val timeUs = anchorUs + frames * US_PER_S / rate
            val plain = original
            val g = loudness.next(timeUs, enabled && !plain, if (enabled) sound?.plainDb ?: 0f else 0f)
            for (c in 0 until channels) ins[i + c] *= g
            if (sinceVoice == 0) shaper.use(voiceAt(timeUs))
            if (++sinceVoice == VoiceChain.CONTROL) sinceVoice = 0
            shaper.frame(ins, i)
            val duck = music.next(timeUs, duckMusic && !plain)
            var m = 0f
            for (c in 0 until channels) {
                val x = ins[i++] * duck
                put(c, x)
                val a = if (x < 0f) -x else x
                if (a > m) m = a
            }
            frameMax[historyAt] = m
            step()
        }
        pcm.write(replaceOutputBuffer(n * if (float) FLOAT_BYTES else SHORT_BYTES), n, float)
    }

    /**
     * Pushes the tail of the delay line out: [latency] frames of silence through the limiter, once per stream.
     * Media3's pipeline calls this again on every pass while it drains (whenever the processor ahead of this one,
     * e.g. the sink's gapless trimming, has ended); a second tail would keep the processor from ever ending, and
     * the drain that skip silence, speed changes and the end of an episode wait for would never finish.
     */
    override fun onQueueEndOfStream() {
        if (tailed || latency == 0 || frames == 0L) return
        tailed = true
        pcm.ensure(latency * channels)
        outAt = 0
        repeat(latency) {
            for (c in 0 until channels) put(c, 0f)
            frameMax[historyAt] = 0f
            step()
        }
        val n = latency * channels
        pcm.write(replaceOutputBuffer(n * if (float) FLOAT_BYTES else SHORT_BYTES), n, float)
    }

    /** Asks for the episode's sound again now and then ([POLL_MS]). */
    private fun poll() {
        if (++sincePoll < pollFrames) return
        sincePoll = 0
        val now = sounds(mediaId)
        if (now === sound) return
        sound = now
        followSound()
    }

    private fun followSound() {
        loudness.follow(sound?.gain)
        music.follow(sound?.music)
    }

    /** The profile at [timeUs]: the speaker's own with the listener's [mode]; put together only on a change. */
    private fun voiceAt(timeUs: Long): VoiceProfile {
        val plain = original
        val own = sound?.voices?.takeUnless { plain }?.at(timeUs) ?: VoiceProfile.NONE
        val chosen = if (plain) VoiceProfile.NONE else mode
        if (own !== lastVoice || chosen !== lastMode) {
            lastVoice = own
            lastMode = chosen
            voice = own + chosen
        }
        return voice
    }

    private fun put(c: Int, x: Float) {
        history[historyAt * channels + c] = x
        history[(historyAt + TAPS) * channels + c] = x
    }

    /** One frame through the limiter; its input is already in [history] at [historyAt]. */
    private fun step() {
        // Delay line: keep this frame for later, read the frame from [latency] frames ago.
        val slot = delayAt * channels
        for (c in 0 until channels) delay[slot + c] = history[historyAt * channels + c]
        val outSlot = ((delayAt + 1) % (latency + 1)) * channels
        delayAt = (delayAt + 1) % (latency + 1)

        // Requirement for the frame INTERP_DELAY ago: its sample and the three interpolated points after it.
        // No interpolated point exceeds PEAK_BOUND · max|x| over the taps: below the ceiling there's nothing to find.
        val peak = framePeak()
        historyAt = (historyAt + 1) % TAPS
        // The points between two frames scale with both frames' gains: each requirement holds for its neighbour too.
        val required = if (peak > ceiling) ceiling / peak else 1f
        val s = frames - INTERP_DELAY
        if (s >= 0) push(s, if (required < lastRequired) required else lastRequired)
        lastRequired = required

        // Attack: minimum over the look-ahead window, then a box average of the same length.
        val env = if (dequeSize > 0) dequeVal[dequeHead] else 1f
        boxSum += env - box[boxAt]
        box[boxAt] = env
        boxAt = (boxAt + 1) % attack
        val average = (boxSum / attack).toFloat()
        val target = if (average > 1f) 1f else average
        limiterGain = if (target < limiterGain) target else limiterGain + (target - limiterGain) * release
        if (limiterGain < 1f) limited++

        val outs = pcm.outs
        for (c in 0 until channels) outs[outAt++] = delay[outSlot + c] * limiterGain
        frames++
    }

    /** Sliding minimum over the last [attack] + 1 requirements (monotonic deque in fixed rings). */
    private fun push(index: Long, value: Float) {
        val cap = dequeIdx.size
        while (dequeSize > 0 && dequeVal[(dequeHead + dequeSize - 1) % cap] >= value) dequeSize--
        val at = (dequeHead + dequeSize) % cap
        dequeIdx[at] = index
        dequeVal[at] = value
        dequeSize++
        while (dequeIdx[dequeHead] < index - attack) {
            dequeHead = (dequeHead + 1) % cap
            dequeSize--
        }
    }

    /** The frame's true peak over all channels, or 0 when the bound shows it can't reach the ceiling. */
    private fun framePeak(): Float {
        var window = 0f
        for (m in frameMax) if (m > window) window = m
        if (window * PEAK_BOUND <= ceiling) return 0f
        var peak = 0f
        for (c in 0 until channels) {
            val p = truePeak(c)
            if (p > peak) peak = p
        }
        return peak
    }

    /** max(|x|) over the sample [INTERP_DELAY] frames back and the 4× points between it and the next. */
    private fun truePeak(c: Int): Float {
        var peak = 0f
        val newest = historyAt + TAPS
        for (phase in 0 until OVERSAMPLING) {
            var acc = 0f
            val taps = PHASES[phase]
            for (i in taps.indices) acc += taps[i] * history[(newest - i) * channels + c]
            val a = if (acc < 0f) -acc else acc
            if (a > peak) peak = a
        }
        return peak
    }

    /** Frames the limiter reduced since the last flush (tests, diagnostics). */
    val limitedFrames: Long get() = limited

    companion object {
        const val DEFAULT_CEILING_DBTP = -1f
        const val ATTACK_MS = 2.0
        const val RELEASE_MS = 100.0
        const val POLL_MS = 1_000
        const val OVERSAMPLING = 4

        /** Taps per polyphase branch; the prototype has OVERSAMPLING·TAPS_PER_PHASE + 1 taps. */
        private const val TAPS_PER_PHASE = 12
        private const val TAPS = TAPS_PER_PHASE + 1
        private const val INTERP_DELAY = TAPS_PER_PHASE / 2
        private const val MS_PER_S = 1_000.0
        private const val US_PER_S = 1_000_000L
        private const val DB_PER_DECADE = 20.0
        private const val DB_TO_LINEAR = 10.0
        private const val SHORT_BYTES = 2
        private const val FLOAT_BYTES = 4
        private const val BLACKMAN_A0 = 0.42
        private const val BLACKMAN_A1 = 0.5
        private const val BLACKMAN_A2 = 0.08

        /**
         * Polyphase branches of a 4× interpolator: windowed sinc h[k] = sinc((k − M)/4)·w[k], k = 0 … 2M with
         * M = 4·[INTERP_DELAY], Blackman window. Branch q holds h[q + 4i] for i = 0 … [TAPS_PER_PHASE] (q = 0 is
         * the sample itself, delayed by [INTERP_DELAY]) and estimates the signal [INTERP_DELAY] − q/4 frames back.
         * Each branch is normalised to unit DC gain so a constant reads as itself.
         */
        private val PHASES: Array<FloatArray> = run {
            val m = OVERSAMPLING * INTERP_DELAY
            val n = 2 * m
            val h = DoubleArray(n + 1) { k ->
                val x = (k - m).toDouble() / OVERSAMPLING
                val sinc = if (x == 0.0) 1.0 else kotlin.math.sin(PI * x) / (PI * x)
                val w = BLACKMAN_A0 - BLACKMAN_A1 * cos(2 * PI * k / n) + BLACKMAN_A2 * cos(4 * PI * k / n)
                sinc * w
            }
            Array(OVERSAMPLING) { q ->
                val taps = DoubleArray(TAPS) { i -> h.getOrElse(q + OVERSAMPLING * i) { 0.0 } }
                val dc = taps.sum()
                FloatArray(TAPS) { (taps[it] / dc).toFloat() }
            }
        }

        /** max over the branches of Σ|h|, with room for float rounding: |interpolated| ≤ this · max|x|. */
        private val PEAK_BOUND: Float =
            PHASES.maxOf { taps -> taps.sumOf { abs(it).toDouble() } }.times(1 + BOUND_MARGIN).toFloat()
        private const val BOUND_MARGIN = 1e-4
    }
}
