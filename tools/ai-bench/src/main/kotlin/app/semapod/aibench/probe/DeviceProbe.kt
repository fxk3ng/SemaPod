/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.probe

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.google.ai.edge.litert.Environment
import org.json.JSONArray
import org.json.JSONObject

/** Static device facts + LiteRT accelerator availability. Everything here is cheap and side-effect free. */
object DeviceProbe {
    fun probe(context: Context): JSONObject {
        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val power = context.getSystemService(PowerManager::class.java)
        return JSONObject()
            .put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL)
            .put("device", Build.DEVICE)
            .put("socManufacturer", Build.SOC_MANUFACTURER)
            .put("socModel", Build.SOC_MODEL)
            .put("androidRelease", Build.VERSION.RELEASE)
            .put("sdkInt", Build.VERSION.SDK_INT)
            .put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
            .put("isEmulator", isEmulator())
            .put("totalRamMb", mem.totalMem / BYTES_PER_MB)
            .put("availRamMb", mem.availMem / BYTES_PER_MB)
            .put("lowRamDevice", am.isLowRamDevice)
            .put("memoryClassMb", am.memoryClass)
            .put("largeMemoryClassMb", am.largeMemoryClass)
            .put("cpuCores", Runtime.getRuntime().availableProcessors())
            .put("thermalStatus", power.currentThermalStatus)
            .put(
                "thermalHeadroom10s",
                power.getThermalHeadroom(HEADROOM_FORECAST_S).toDouble().takeUnless { it.isNaN() } ?: JSONObject.NULL,
            )
            .put("litert", liteRtAccelerators(context))
    }

    /** Which LiteRT accelerators the runtime reports. NPU needs a vendor dispatch library; reported as-is. */
    private fun liteRtAccelerators(context: Context): JSONObject = try {
        val env = Environment.create(context)
        JSONObject().put("available", JSONArray(env.getAvailableAccelerators().map { it.name }.sorted()))
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) { // probe must never crash; record what failed
        JSONObject().put("error", "${e.javaClass.simpleName}: ${e.message}")
    }

    fun isEmulator(): Boolean = Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish") ||
        Build.PRODUCT.contains("sdk") || Build.FINGERPRINT.startsWith("generic")

    private const val BYTES_PER_MB = 1024L * 1024L
    private const val HEADROOM_FORECAST_S = 10
}
