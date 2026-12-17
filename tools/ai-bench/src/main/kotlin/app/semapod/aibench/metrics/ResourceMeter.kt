/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.metrics

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What one measured block cost. Energy is only meaningful when the phone is not charging. */
data class ResourceUsage(
    val wallS: Double,
    val peakRssMb: Double,
    val chargeUsedMah: Double?,
    val energyEstimateMwh: Double?,
    val charging: Boolean,
    val thermalStatusBefore: Int,
    val thermalStatusAfter: Int,
    val thermalHeadroomBefore: Float?,
    val thermalHeadroomAfter: Float?,
)

/**
 * Measures wall time, peak resident memory and battery charge for a block.
 *
 * - Peak RSS: VmRSS of this process sampled every [sampleMs] (native allocations from ONNX
 *   Runtime / LiteRT count; AICore runs in its own process, so Gemini Nano memory is *not* included).
 * - Charge: BatteryManager CHARGE_COUNTER delta (µAh). Coarse (fuel-gauge resolution is mAh-scale),
 *   so only blocks of minutes give usable numbers. Energy ≈ charge × voltage at start.
 */
class ResourceMeter(private val context: Context, private val sampleMs: Long = 50) {
    suspend fun <T> measure(block: suspend () -> T): Pair<T, ResourceUsage> = withContext(Dispatchers.Default) {
        val battery = context.getSystemService(BatteryManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val charging = isCharging()
        val voltageV = batteryVoltageMv()?.div(MILLI)
        val chargeBefore = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 }
        val thermalBefore = power.currentThermalStatus
        val headroomBefore = power.getThermalHeadroom(HEADROOM_FORECAST_S).takeUnless { it.isNaN() }

        var peakKb = rssKb()
        val sampler = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                peakKb = maxOf(peakKb, rssKb())
                delay(sampleMs)
            }
        }
        val t0 = System.nanoTime()
        val result = try {
            block()
        } finally {
            sampler.cancel()
        }
        val wallS = (System.nanoTime() - t0) / NANOS
        peakKb = maxOf(peakKb, rssKb())

        val chargeAfter = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 }
        val usedMah = if (chargeBefore != null && chargeAfter != null &&
            !charging
        ) {
            (chargeBefore - chargeAfter) / MILLI
        } else {
            null
        }
        result to ResourceUsage(
            wallS = wallS,
            peakRssMb = peakKb / KB_PER_MB,
            chargeUsedMah = usedMah,
            energyEstimateMwh = if (usedMah != null && voltageV != null) usedMah * voltageV else null,
            charging = charging,
            thermalStatusBefore = thermalBefore,
            thermalStatusAfter = power.currentThermalStatus,
            thermalHeadroomBefore = headroomBefore,
            thermalHeadroomAfter = power.getThermalHeadroom(HEADROOM_FORECAST_S).takeUnless { it.isNaN() },
        )
    }

    private fun isCharging(): Boolean {
        val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun batteryVoltageMv(): Double? =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }?.toDouble()

    companion object {
        private const val NANOS = 1e9
        private const val MILLI = 1000.0
        private const val KB_PER_MB = 1024.0
        private const val HEADROOM_FORECAST_S = 10

        /** Current resident set size of this process in kB, from /proc/self/status. */
        fun rssKb(): Long = File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("VmRSS:") }?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
        }
    }
}
