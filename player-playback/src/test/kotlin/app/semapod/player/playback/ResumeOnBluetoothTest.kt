/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeMediaSourceFactory
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AudioDeviceInfoBuilder
import java.time.Duration

class BluetoothResumePolicyTest {
    private val policy = BluetoothResumePolicy()

    @Test
    fun aFocusGrabRightAfterTheConnectionIsUndone() {
        assertFalse(policy.connected(1_000))
        assertTrue(policy.systemPaused(1_200))
    }

    @Test
    fun aDeviceSwitchIsUndoneWhenTheNewDeviceComesWithinHalfAMinute() {
        assertFalse(policy.systemPaused(0)) // the old earbuds leave
        assertTrue(policy.connected(25_000))
        assertFalse(policy.systemPaused(100_000)) // long after: a pause of its own
    }

    @Test
    fun aConnectionLongAfterThePauseOrThePausersOwnPauseStays() {
        assertFalse(policy.systemPaused(0))
        assertFalse(policy.connected(31_000))
        assertFalse(policy.systemPaused(60_000))
        policy.forget() // the listener paused instead
        assertFalse(policy.connected(61_000))
    }

    @Test
    fun aSecondGrabRightAfterResumingIsUndoneToo() {
        assertFalse(policy.connected(0))
        assertTrue(policy.systemPaused(100))
        assertTrue(policy.systemPaused(2_500))
        assertFalse(policy.systemPaused(12_000))
    }
}

/** S1-23 on a real player: the Pixel's case, a companion app's connection sound taking the focus. */
@RunWith(RobolectricTestRunner::class)
class ResumeOnBluetoothTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val player: ExoPlayer = TestExoPlayerBuilder(context)
        .setMediaSourceFactory(FakeMediaSourceFactory())
        .build()
    private var enabled = true
    private lateinit var resume: ResumeOnBluetooth

    @Before
    fun setUp() {
        player.setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
            true,
        )
        resume = ResumeOnBluetooth(context, player, { enabled }, main)
        resume.attach()
        player.setMediaItem(MediaItem.Builder().setMediaId("1").setUri("https://e.org/1.mp3").build())
        player.prepare()
        player.play()
        settle() // Media3 1.11 asks for the focus on its playback thread
    }

    @After
    fun tearDown() {
        resume.detach()
        main.cancel()
        player.release()
    }

    @Test
    fun theConnectionSoundEndsAndTheEpisodeGoesOn() {
        connectEarbuds()
        audio.setIsMusicActive(true) // the companion app plays its sound
        loseFocus()
        assertFalse(player.playWhenReady)
        idle(Duration.ofSeconds(4))
        assertFalse(player.playWhenReady) // waits while the sound plays
        audio.setIsMusicActive(false)
        // Soon after the sound: in 100 ms steps, since the player's own thread is real and a loaded machine
        // (the full gate) can deliver the pause a little late.
        var waited = 0
        while (!player.playWhenReady && waited < SOON_MS) {
            Thread.sleep(REAL_MS) // the clock is simulated, the player's thread isn't: let it catch up
            idle(Duration.ofMillis(STEP_MS))
            waited += STEP_MS.toInt()
        }
        assertTrue(player.playWhenReady)
    }

    @Test
    fun offInTheSettingsNothingResumes() {
        enabled = false
        connectEarbuds()
        loseFocus()
        idle(Duration.ofSeconds(5))
        assertFalse(player.playWhenReady)
    }

    @Test
    fun aPauseByTheListenerStays() {
        player.pause()
        connectEarbuds()
        idle(Duration.ofSeconds(5))
        assertFalse(player.playWhenReady)
    }

    @Test
    fun anotherAppStillPlayingAfterTwentySecondsWins() {
        connectEarbuds()
        audio.setIsMusicActive(true)
        loseFocus()
        idle(Duration.ofSeconds(25))
        audio.setIsMusicActive(false)
        idle(Duration.ofSeconds(5))
        assertFalse(player.playWhenReady)
        assertEquals(1, player.mediaItemCount)
    }

    private fun connectEarbuds() {
        audio.addOutputDevice(
            AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build(),
            true,
        )
        idle()
    }

    private fun loseFocus() {
        audio.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        settle()
    }

    private fun settle() = TestPlayerRunHelper.advance(player).untilPendingCommandsAreFullyHandled()

    /** Main-looper time; the player's own changes (a resume) are then run through. */
    private fun idle(d: Duration = Duration.ZERO) {
        shadowOf(Looper.getMainLooper()).idleFor(d)
        settle()
    }

    private companion object {
        const val REAL_MS = 10L
        const val STEP_MS = 100L
        const val SOON_MS = 10_000 // virtual time; well inside the 20 s the resume may wait for a sound
    }
}
