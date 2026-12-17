/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player

/**
 * Settings → Playback → "Pause when an AirPod comes out" (S5-07, opt-in): reads the pods' in-ear state from their
 * Bluetooth LE broadcasts ([PodsFrame]) and pauses or resumes per [EarDetectionPolicy].
 *
 * Scans only while the setting is on, "Nearby devices" is granted, a Bluetooth media output is connected, and
 * something plays (or a pause of ours waits for the pod to come back). The controller filters for Apple's
 * proximity-pairing frames, so the app wakes only for those. Nothing is stored or sent; the frames are read and
 * dropped.
 */
class PauseOnEarOut(
    private val context: Context,
    private val player: Player,
    private val enabled: () -> Boolean,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val policy = EarDetectionPolicy()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(player.applicationLooper)
    private var scanning: ScanCallback? = null
    private var ourPause = false
    private var lastStatus = -1

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (ourPause) {
                ourPause = false
            } else if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                policy.listenerActed()
            }
            refresh()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = refresh()
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            policy.reset()
            refresh()
        }
    }

    fun attach() {
        player.addListener(listener)
        audio.registerAudioDeviceCallback(devices, handler)
        refresh()
    }

    fun detach() {
        audio.unregisterAudioDeviceCallback(devices)
        player.removeListener(listener)
        stop()
    }

    /** Starts or stops the scan to match the setting, the permission, the output and the player. */
    fun refresh() {
        val wanted = enabled() && permitted() && bluetoothOutput() && (player.playWhenReady || policy.waiting)
        if (wanted && scanning == null) {
            start()
        } else if (!wanted && scanning != null) {
            stop()
        }
        if (!enabled()) policy.reset()
    }

    private fun permitted() =
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED

    private fun bluetoothOutput() =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in ResumeOnBluetooth.MEDIA_TYPES }

    @SuppressLint("MissingPermission") // permitted() checked by refresh()
    private fun start() {
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setManufacturerData(
                PodsFrame.APPLE_COMPANY_ID,
                byteArrayOf(PodsFrame.TYPE_PROXIMITY_PAIRING.toByte()),
                byteArrayOf(MASK_ALL),
            )
            .build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val data = result.scanRecord?.getManufacturerSpecificData(PodsFrame.APPLE_COMPANY_ID)
                val frame = PodsFrame.parse(data) ?: return
                handler.post { apply(frame, result.rssi) }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "ear detection scan failed: $errorCode")
                scanning = null
            }
        }
        runCatching { scanner.startScan(listOf(filter), settings, callback) }
            .onSuccess { scanning = callback }
            .onFailure { Log.w(TAG, "ear detection scan refused", it) }
    }

    @SuppressLint("MissingPermission") // stopping a scan we started; revoking the permission ends it anyway
    private fun stop() {
        val callback = scanning ?: return
        scanning = null
        runCatching {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(callback)
        }
    }

    private fun apply(frame: PodsFrame, rssi: Int) {
        val action = policy.frame(frame, rssi, playing = player.playWhenReady, nowMs = clock())
        // Logcat only (on the phone): lets a device test check the in-ear bits against what the ears do.
        if (action != EarDetectionPolicy.Action.NONE || frame.status != lastStatus) {
            lastStatus = frame.status
            Log.d(
                TAG,
                "pods model=%04x status=%02x in ear=%d rssi=%d: %s".format(
                    frame.model,
                    frame.status,
                    frame.inEar,
                    rssi,
                    action,
                ),
            )
        }
        when (action) {
            EarDetectionPolicy.Action.PAUSE -> {
                ourPause = true
                player.pause()
            }

            EarDetectionPolicy.Action.RESUME -> {
                ourPause = true
                player.play()
            }

            EarDetectionPolicy.Action.NONE -> Unit
        }
        refresh()
    }

    private companion object {
        const val TAG = "SemaPodEar"
        const val MASK_ALL: Byte = -1
    }
}
