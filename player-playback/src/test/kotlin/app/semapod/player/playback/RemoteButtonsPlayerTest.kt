/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeMediaSourceFactory
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** S1-12: earbuds' "next"/"previous" through [RemoteButtonsPlayer], on a real ExoPlayer with fake media (10 s). */
@RunWith(RobolectricTestRunner::class)
class RemoteButtonsPlayerTest {
    private var prefs = PlaybackPreferences(seekBackMs = 2_000, seekForwardMs = 3_000)
    private lateinit var exo: ExoPlayer
    private lateinit var remote: RemoteButtonsPlayer

    @Before
    fun setUp() {
        exo = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
            .setMediaSourceFactory(FakeMediaSourceFactory())
            .build()
        remote = RemoteButtonsPlayer(exo) { prefs }
    }

    @After
    fun tearDown() = exo.release()

    private fun load(vararg ids: String) {
        exo.setMediaItems(
            ids.map {
                MediaItem.Builder().setMediaId(it).setUri("https://cdn.example.org/$it.mp3").build()
            },
        )
        exo.prepare()
        TestPlayerRunHelper.advance(exo).untilState(Player.STATE_READY)
        exo.seekTo(START_MS)
    }

    @Test
    fun nextAndPreviousSkipWithinTheEpisodeByDefault() {
        load("1")
        assertTrue(remote.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)) // one episode: Media3 alone wouldn't
        assertTrue(remote.availableCommands.contains(Player.COMMAND_SEEK_TO_NEXT))
        remote.seekToNext()
        assertEquals(START_MS + 3_000, exo.currentPosition)
        remote.seekToNextMediaItem()
        assertEquals(START_MS + 6_000, exo.currentPosition)
        remote.seekToPrevious()
        assertEquals(START_MS + 4_000, exo.currentPosition)
        assertEquals(0, exo.currentMediaItemIndex)
    }

    @Test
    fun theSettingsApplyAtTheNextPress() {
        load("1", "2")
        prefs = prefs.copy(seekForwardMs = 1_000)
        remote.seekForward()
        assertEquals(START_MS + 1_000, exo.currentPosition)
        assertEquals(1_000, remote.seekForwardIncrement)
        prefs = prefs.copy(remoteNext = RemoteNext.NEXT_EPISODE)
        remote.seekToNext()
        assertEquals(1, exo.currentMediaItemIndex)
    }

    @Test
    fun nextEpisodeWithNothingQueuedStaysPut() {
        load("1")
        prefs = prefs.copy(remoteNext = RemoteNext.NEXT_EPISODE)
        remote.seekToNextMediaItem()
        assertEquals(0, exo.currentMediaItemIndex)
        assertEquals(START_MS, exo.currentPosition)
    }

    @Test
    fun skippingBackStopsAtTheStart() {
        load("1")
        prefs = prefs.copy(seekBackMs = 60_000)
        remote.seekToPrevious()
        assertEquals(0, exo.currentPosition)
    }

    /**
     * The media session listens through the wrapper; it must hear everything, not only the commands. Before the fix
     * only onAvailableCommandsChanged arrived, so the session's state went stale: the app's pause was sent as play.
     */
    @Test
    fun listenersHearPlaybackChangesAndTheAddedCommands() {
        val heard = mutableListOf<String>()
        var commands: Player.Commands? = null
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                heard += "playing=$isPlaying"
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                heard += "state=$playbackState"
            }

            override fun onEvents(player: Player, events: Player.Events) {
                heard += "events"
            }

            override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                commands = availableCommands
            }
        }
        remote.addListener(listener)
        load("1")
        exo.play()
        TestPlayerRunHelper.advance(exo).untilPendingCommandsAreFullyHandled()
        exo.pause()
        TestPlayerRunHelper.advance(exo).untilPendingCommandsAreFullyHandled()
        TestPlayerRunHelper.advance(exo).untilPendingCommandsAreFullyHandled()
        assertTrue(heard.toString(), "state=${Player.STATE_READY}" in heard)
        assertTrue(heard.toString(), "playing=true" in heard && "playing=false" in heard)
        assertTrue(heard.toString(), "events" in heard)
        assertTrue(commands?.contains(Player.COMMAND_SEEK_TO_NEXT) == true)

        remote.removeListener(listener)
        heard.clear()
        exo.play()
        TestPlayerRunHelper.advance(exo).untilPendingCommandsAreFullyHandled()
        assertEquals(emptyList<String>(), heard)
    }

    private companion object {
        const val START_MS = 1_000L
    }
}
