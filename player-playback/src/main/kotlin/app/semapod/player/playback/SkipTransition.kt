/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.cos

/**
 * The fade-out half of the dip at an ad skip (S3-02d). The fade-in half is
 * [app.semapod.sema.dsp.SeekFadeProcessor], which ramps the new position up after the seek's flush.
 *
 * - **Fade-out:** a seek flushes the audio sink, so a sample-accurate fade-out written into the stream would be
 *   discarded with the buffer. The player volume acts at the output instead. It steps down a raised cosine,
 *   g_k = ½·(1 + cos(π·k/[STEPS])), every [STEP_MS]: about 40 ms. The mixer smooths each step over its own mix
 *   period, so the curve is approximate, not sample-exact.
 * - **Restore:** the volume comes back once the new position actually plays out (`onAudioPositionAdvancing`). By
 *   then the old buffer is gone and the processor's ramp starts near zero. Without that event (paused, or no audio
 *   renderer) it comes back after [RESTORE_TIMEOUT_MS].
 * - **Not a crossfade:** the old and new audio never overlap. That would need a second decoder for the audio
 *   after the ad.
 */
@UnstableApi
internal class SkipTransition(private val player: ExoPlayer) : AnalyticsListener {
    private var playout: CompletableDeferred<Unit>? = null

    fun attach() = player.addAnalyticsListener(this)

    override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
        playout?.complete(Unit)
    }

    suspend fun around(seek: () -> Unit) {
        val volume = player.volume
        try {
            for (k in 1..STEPS) {
                player.volume = volume * gain(k)
                delay(STEP_MS)
            }
            val started = CompletableDeferred<Unit>().also { playout = it }
            seek()
            withTimeoutOrNull(RESTORE_TIMEOUT_MS) { started.await() }
        } finally {
            playout = null
            player.volume = volume
        }
    }

    companion object {
        const val STEPS = 4
        const val STEP_MS = 10L
        const val RESTORE_TIMEOUT_MS = 300L

        fun gain(k: Int): Float = (HALF * (1 + cos(PI * k / STEPS))).toFloat()

        private const val HALF = 0.5
    }
}
