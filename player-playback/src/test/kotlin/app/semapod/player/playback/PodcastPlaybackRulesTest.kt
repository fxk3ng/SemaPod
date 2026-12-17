/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** [PodcastPlaybackRules] on a real ExoPlayer with two fake 10 s episodes: 1 (a show with settings) and 2. */
@RunWith(RobolectricTestRunner::class)
class PodcastPlaybackRulesTest {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val shows = mapOf(1L to MutableStateFlow(PodcastPlayback()), 2L to MutableStateFlow(PodcastPlayback()))
    private val saved = mutableListOf<Pair<Long, Float>>()
    private val handled = mutableListOf<Boolean>()
    private val transitions = mutableListOf<Int>()
    private var global = 1f
    private lateinit var player: ExoPlayer
    private lateinit var rules: PodcastPlaybackRules

    @Before
    fun setUp() {
        player = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
            .setMediaSourceFactory(FakeMediaSourceFactory())
            .build()
        val source = object : PodcastPlaybackSource {
            override fun observe(episodeId: Long): Flow<PodcastPlayback> = shows.getValue(episodeId)

            override suspend fun saveSpeed(episodeId: Long, speed: Float) {
                saved += episodeId to speed
            }
        }
        rules = PodcastPlaybackRules(player, source, { global }, main)
        player.addListener(
            object : Player.Listener {
                // What PlaybackService does with a speed change.
                override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                    handled += rules.listenerChangedSpeed(playbackParameters.speed)
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    transitions += reason
                }
            },
        )
    }

    @After
    fun tearDown() {
        player.release()
        main.cancel()
    }

    private fun start() {
        player.setMediaItems(listOf(item(1), item(2)))
        rules.attach()
        player.prepare()
        TestPlayerRunHelper.advance(player).untilState(Player.STATE_READY)
        settle()
        transitions.clear() // the playlist being set
    }

    private fun item(id: Long) = MediaItem.Builder().setMediaId("$id").setUri("https://cdn.example.org/$id.mp3").build()

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
        TestPlayerRunHelper.advance(player).untilPendingCommandsAreFullyHandled()
    }

    @Test
    fun eachShowPlaysAtItsOwnSpeedTheOthersAtTheGlobalOne() {
        shows.getValue(1).value = PodcastPlayback(speed = 1.5f)
        start()
        assertEquals(1.5f, player.playbackParameters.speed)
        player.seekToNextMediaItem()
        settle()
        assertEquals(1f, player.playbackParameters.speed)
        assertEquals("our own changes aren't the listener's", listOf(true, true), handled)
    }

    @Test
    fun aSpeedChangeGoesToTheShowWithItsOwnSpeedOtherwiseItIsGlobal() {
        shows.getValue(1).value = PodcastPlayback(speed = 1.5f)
        start()
        handled.clear()
        player.playbackParameters = PlaybackParameters(2f)
        settle()
        assertEquals(listOf(1L to 2f), saved)
        player.seekToNextMediaItem()
        settle()
        handled.clear()
        player.playbackParameters = PlaybackParameters(1.25f)
        settle()
        assertEquals(listOf(false), handled) // the service keeps it as the global speed
        assertEquals(listOf(1L to 2f), saved)
    }

    @Test
    fun anEpisodeFromItsBeginningStartsAfterTheIntro() {
        shows.getValue(1).value = PodcastPlayback(skipFirstMs = 2_000)
        start()
        assertTrue("at ${player.currentPosition}", player.currentPosition >= 2_000)
    }

    @Test
    fun crossingIntoTheOutroEndsTheEpisodeAsIfPlayedOut() {
        shows.getValue(1).value = PodcastPlayback(skipLastMs = 3_000)
        start()
        TestPlayerRunHelper.playUntilPosition(player, 0, 5_000)
        player.play()
        TestPlayerRunHelper.advance(player).untilPositionAtLeast(1, 0)
        settle()
        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(listOf(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO), transitions)
    }

    @Test
    fun aSeekIntoTheOutroPlaysIt() {
        shows.getValue(1).value = PodcastPlayback(skipLastMs = 3_000)
        start()
        player.seekTo(8_000)
        player.play()
        TestPlayerRunHelper.playUntilPosition(player, 0, 9_000)
        settle()
        assertEquals(0, player.currentMediaItemIndex)
        assertTrue(transitions.isEmpty())
    }
}
