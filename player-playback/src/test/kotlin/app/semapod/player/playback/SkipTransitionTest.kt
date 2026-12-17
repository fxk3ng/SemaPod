/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeMediaSourceFactory
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * The fade-out half of the skip dip. Fake renderers never report audio playout, so this exercises the restore
 * timeout; the playout event path needs a real audio renderer (DT-021).
 */
@RunWith(RobolectricTestRunner::class)
class SkipTransitionTest {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val player: ExoPlayer = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
        .setMediaSourceFactory(FakeMediaSourceFactory())
        .build()

    @After
    fun tearDown() {
        player.release()
        main.cancel()
    }

    @Test
    fun rampsDownSeeksThenRestoresTheVolume() {
        player.setMediaItem(MediaItem.Builder().setMediaId("1").setUri("https://cdn.example.org/1.mp3").build())
        player.prepare()
        TestPlayerRunHelper.playUntilPosition(player, 0, START_MS)
        player.volume = START_VOLUME
        val volumes = mutableListOf<Float>()
        player.addListener(
            object : Player.Listener {
                override fun onVolumeChanged(volume: Float) {
                    volumes += volume
                }
            },
        )
        val transition = SkipTransition(player).also { it.attach() }
        var seekedAtVolume = -1f
        main.launch {
            transition.around {
                seekedAtVolume = player.volume
                player.seekTo(TARGET_MS)
            }
        }
        repeat(ROUNDS) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SkipTransition.STEP_MS))
            TestPlayerRunHelper.advance(player).untilPendingCommandsAreFullyHandled()
        }
        val ramp = (1..SkipTransition.STEPS).map { START_VOLUME * SkipTransition.gain(it) }
        assertEquals(ramp + START_VOLUME, volumes)
        assertTrue(volumes.take(SkipTransition.STEPS).zipWithNext().all { (a, b) -> b < a })
        assertEquals(0f, seekedAtVolume, 1e-6f) // the seek happens fully faded out
        assertEquals(START_VOLUME, player.volume)
        assertTrue(player.currentPosition >= TARGET_MS)
    }

    private companion object {
        const val START_MS = 3_000L
        const val TARGET_MS = 7_000L
        const val START_VOLUME = 0.8f
        const val ROUNDS = 40 // 400 ms: 4 ramp steps + the 300 ms restore timeout
    }
}
