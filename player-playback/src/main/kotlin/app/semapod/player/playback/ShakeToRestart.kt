/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.VibratorManager
import kotlin.math.sqrt

/**
 * A shake: two jolts of more than [thresholdG] (total acceleration, in g) within [windowMs], at least [gapMs]
 * apart (one jolt is a bump on the nightstand; a shake swings back and forth). Pure, for tests.
 */
class ShakeDetector(
    private val thresholdG: Float = THRESHOLD_G,
    private val windowMs: Long = WINDOW_MS,
    private val gapMs: Long = GAP_MS,
) {
    private var firstJoltMs: Long? = null
    private var lastJoltMs: Long? = null

    /** One accelerometer sample in m/s²; true when it completes a shake. */
    fun sample(timeMs: Long, x: Float, y: Float, z: Float): Boolean {
        val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        val last = lastJoltMs
        if (g < thresholdG || (last != null && timeMs - last < gapMs)) return false
        lastJoltMs = timeMs
        val first = firstJoltMs
        val shake = first != null && timeMs - first <= windowMs
        firstJoltMs = if (shake) null else timeMs
        return shake
    }

    fun reset() {
        firstJoltMs = null
        lastJoltMs = null
    }

    companion object {
        const val THRESHOLD_G = 2.2f
        const val WINDOW_MS = 1_000L
        const val GAP_MS = 120L
    }
}

/**
 * S5-09, "shake to restart": while [listen] is on (the sleep timer's last minutes), a shake of the
 * phone calls [onShake] and confirms it with a short vibration. The accelerometer is off the rest of the time.
 */
class ShakeToRestart(context: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    private val detector = ShakeDetector()
    private val main = Handler(Looper.getMainLooper())
    private var on = false

    fun listen(wanted: Boolean) {
        if (wanted == on) return
        val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        on = wanted && accelerometer != null
        if (on) {
            detector.reset()
            sensors?.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME, main)
        } else {
            sensors?.unregisterListener(this)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        if (detector.sample(event.timestamp / NS_PER_MS, x, y, z)) {
            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
            onShake()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val NS_PER_MS = 1_000_000L
    }
}
