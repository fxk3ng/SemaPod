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
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** S3-06a's glue on a real player: it must survive an empty queue (crash on the Pixel, 2026-12-08). */
@RunWith(RobolectricTestRunner::class)
class SpeechEnhancementTest {
    private val errors = mutableListOf<Throwable>()
    private val main = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> errors += e },
    )
    private val player: ExoPlayer = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
        .setMediaSourceFactory(FakeMediaSourceFactory())
        .build()
    private val switches = mutableMapOf<Long, MutableStateFlow<Boolean>>()
    private val strong = MutableStateFlow(false)

    private fun enhancement() = SpeechEnhancement(
        source = { id -> switches.getOrPut(id) { MutableStateFlow(false) } },
        streams = { null },
        strong = strong,
        scope = main,
    )

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @After
    fun tearDown() {
        main.cancel()
        player.release()
    }

    @Test
    fun anEmptyQueueIsNoCurrentItemAndNoCrash() {
        enhancement().attach(player)
        idle()
        strong.value = true // the strength changes with nothing playing
        idle()
        assertEquals(emptyList<Throwable>(), errors)
    }

    @Test
    fun flippingThePlayingEpisodesSwitchSeeksInPlace() {
        val seeks = mutableListOf<Int>()
        player.addListener(
            object : Player.Listener {
                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    seeks += reason
                }
            },
        )
        enhancement().attach(player)
        player.setMediaItems(listOf(item(1), item(2)))
        player.prepare()
        idle()
        switches.getValue(2).value = true // the next item: no seek
        idle()
        assertEquals(emptyList<Int>(), seeks)
        switches.getValue(1).value = true // the current item: applied now
        idle()
        assertEquals(listOf(Player.DISCONTINUITY_REASON_SEEK), seeks)
        assertEquals(emptyList<Throwable>(), errors)
    }

    private fun item(id: Long) = MediaItem.Builder().setMediaId(id.toString()).setUri("https://e.org/$id.mp3").build()
}
