/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * When a pause the system made and a Bluetooth output connecting belong together (S1-23). Two shapes seen:
 * - an earbud companion app takes the audio focus for its connection sound as the earbuds connect (Pixel,
 *   2026-12-08: AndroPods, 6 s), and Media3 treats that as a permanent loss and pauses;
 * - switching from one Bluetooth device to another: the first one leaving is "becoming noisy" and pauses.
 *
 * A pause up to [beforeMs] before the connection or up to [afterMs] after it is due. A pause by the listener
 * (or any play) forgets the pause, so only the system's own pauses are undone.
 */
class BluetoothResumePolicy(private val beforeMs: Long = PAUSE_BEFORE_MS, private val afterMs: Long = PAUSE_AFTER_MS) {
    private var pausedAt: Long? = null
    private var connectedAt: Long? = null

    /** The system paused (focus loss, becoming noisy); true when playback should resume. */
    fun systemPaused(nowMs: Long): Boolean {
        pausedAt = nowMs
        return due()
    }

    /** A Bluetooth output connected; true when playback should resume. */
    fun connected(nowMs: Long): Boolean {
        connectedAt = nowMs
        return due()
    }

    /** The listener paused, or playback started: nothing to undo. */
    fun forget() {
        pausedAt = null
    }

    private fun due(): Boolean {
        val p = pausedAt
        val c = connectedAt
        // The connection is kept: a second grab right after resuming (still within afterMs) is undone too.
        val fits = p != null && c != null && c - p in -afterMs..beforeMs
        if (fits) pausedAt = null
        return fits
    }

    companion object {
        /** Switching devices: the old one leaves (pause), the new one connects some seconds later. */
        const val PAUSE_BEFORE_MS = 30_000L

        /** A connection sound takes the focus right after the connection. */
        const val PAUSE_AFTER_MS = 10_000L
    }
}

/**
 * Glue for [BluetoothResumePolicy] (S1-23, Settings → Playback → "Keep playing when Bluetooth connects"): watches
 * the outputs and the player's pause reasons, and when due resumes once no other app plays media any more (the
 * connection sound is over), within [MAX_WAIT_MS].
 */
class ResumeOnBluetooth(
    context: Context,
    private val player: Player,
    private val enabled: () -> Boolean,
    private val scope: CoroutineScope,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val policy = BluetoothResumePolicy()
    private var waiting: Job? = null

    /** Outputs present at registration: Android reports them once as "added", which isn't a connection. */
    private val known = mutableSetOf<Int>()

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            val fresh = added.filter { it.type in MEDIA_TYPES && known.add(it.id) }
            if (fresh.isNotEmpty()) resumeIf(policy.connected(clock()))
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            removed.forEach { known.remove(it.id) }
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason in SYSTEM_PAUSES) {
                resumeIf(policy.systemPaused(clock()))
            } else {
                policy.forget()
                waiting?.cancel()
            }
        }
    }

    fun attach() {
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in MEDIA_TYPES }.forEach { known += it.id }
        player.addListener(listener)
        audio.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
    }

    fun detach() {
        audio.unregisterAudioDeviceCallback(devices)
        player.removeListener(listener)
        waiting?.cancel()
    }

    private fun resumeIf(due: Boolean) {
        if (!due || !enabled() || waiting?.isActive == true) return
        waiting = scope.launch {
            val quiet = withTimeoutOrNull(MAX_WAIT_MS) {
                delay(SETTLE_MS)
                while (audio.isMusicActive) delay(POLL_MS)
            }
            if (quiet != null && !player.playWhenReady && player.mediaItemCount > 0) player.play()
        }
    }

    companion object {
        /** Bluetooth outputs that carry media: A2DP, LE Audio headsets and speakers, hearing aids. */
        val MEDIA_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )
        val SYSTEM_PAUSES = setOf(
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS,
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY,
        )

        /** A connection sound often starts a moment after the connection itself. */
        const val SETTLE_MS = 1_000L
        const val POLL_MS = 250L

        /** Another app still playing after this is the listener's choice, not a connection sound. */
        const val MAX_WAIT_MS = 20_000L
    }
}
