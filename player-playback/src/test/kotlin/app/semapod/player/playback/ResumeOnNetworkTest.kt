/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import android.net.ConnectivityManager
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

class PlaybackProblemTest {
    @Test
    fun mediaCodesMapToWhatTheListenerCanDo() {
        assertEquals(
            PlaybackProblem.OFFLINE,
            PlaybackProblem.of(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
        )
        assertEquals(
            PlaybackProblem.OFFLINE,
            PlaybackProblem.of(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT),
        )
        assertEquals(PlaybackProblem.UNAVAILABLE, PlaybackProblem.of(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertEquals(PlaybackProblem.UNAVAILABLE, PlaybackProblem.of(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertEquals(
            PlaybackProblem.UNPLAYABLE,
            PlaybackProblem.of(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED),
        )
        assertEquals(PlaybackProblem.UNPLAYABLE, PlaybackProblem.of(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertEquals(
            PlaybackProblem.UNPLAYABLE,
            PlaybackProblem.of(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED),
        )
        assertEquals(PlaybackProblem.OTHER, PlaybackProblem.of(PlaybackException.ERROR_CODE_UNSPECIFIED))
    }
}

class NetworkRetryPolicyTest {
    private val policy = NetworkRetryPolicy()

    @Test
    fun onlyAnOfflineStopTheListenerStillWantsWaitsForTheNetwork() {
        assertTrue(policy.failed(PlaybackProblem.OFFLINE, playWhenReady = true))
        assertFalse(policy.failed(PlaybackProblem.OFFLINE, playWhenReady = false))
        assertFalse(policy.failed(PlaybackProblem.UNAVAILABLE, playWhenReady = true))
    }

    @Test
    fun retriesAreCappedUntilSomethingPlays() {
        repeat(NetworkRetryPolicy.MAX_TRIES) { assertTrue(policy.networkUp(stillFailed = true, playWhenReady = true)) }
        assertFalse(policy.networkUp(stillFailed = true, playWhenReady = true))
        assertFalse(policy.failed(PlaybackProblem.OFFLINE, playWhenReady = true))
        policy.played()
        assertTrue(policy.networkUp(stillFailed = true, playWhenReady = true))
    }

    @Test
    fun nothingToDoWhenThePlayerRecoveredOrWasPaused() {
        assertFalse(policy.networkUp(stillFailed = false, playWhenReady = true))
        assertFalse(policy.networkUp(stillFailed = true, playWhenReady = false))
    }
}

/** S5-02 on a real player: a stream that can't connect waits for a network, then prepares again by itself. */
@RunWith(RobolectricTestRunner::class)
class ResumeOnNetworkTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val connectivity = shadowOf(context.getSystemService(ConnectivityManager::class.java))
    private val player: ExoPlayer = TestExoPlayerBuilder(context).build()
    private lateinit var resume: ResumeOnNetwork

    @Before
    fun setUp() {
        resume = ResumeOnNetwork(context, player).also { it.attach() }
        // Port 1 refuses at once: what a dead connection looks like to the player.
        player.setMediaItem(MediaItem.fromUri("http://127.0.0.1:1/episode.mp3"))
        player.prepare()
        player.play()
    }

    @After
    fun tearDown() {
        resume.detach()
        player.release()
    }

    @Test
    fun anOfflineStopRetriesWhenTheNetworkIsBack() {
        val error = TestPlayerRunHelper.advance(player).untilPlayerError()
        assertEquals(PlaybackProblem.OFFLINE, PlaybackProblem.of(error.errorCode))
        val waiting = connectivity.networkCallbacks.single()

        var preparedAgain = false
        player.addListener(
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_BUFFERING) preparedAgain = true
                }
            },
        )
        waiting.onAvailable(checkNotNull(context.getSystemService(ConnectivityManager::class.java).activeNetwork))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertTrue(preparedAgain) // it fails again here (port 1), but it tried
        assertTrue(player.playWhenReady)
    }

    @Test
    fun aPauseMeansThereIsNothingToResume() {
        TestPlayerRunHelper.advance(player).untilPlayerError()
        player.pause()
        assertTrue(connectivity.networkCallbacks.isEmpty())
    }
}
