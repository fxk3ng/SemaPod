/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooGenericExceptionCaught") // Each bench row records its own failure and the run goes on.

package app.semapod.aibench

import android.content.Context
import android.util.Log
import app.semapod.aibench.engines.EngineUnavailable
import app.semapod.aibench.metrics.ResourceMeter
import app.semapod.aibench.metrics.ResourceUsage
import app.semapod.aibench.probe.MlKitProbe
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** What every suite needs: options, the meter, the report and logging. */
class BenchContext(
    val android: Context,
    val options: BenchOptions,
    private val report: JSONObject,
    private val reportFile: File,
    private val log: (String) -> Unit,
) {
    val meter = ResourceMeter(android)

    /** Adds a new top-level array to the report and returns it. */
    fun section(name: String): JSONArray = JSONArray().also { report.put(name, it) }

    /**
     * Runs one bench row: [block] fills [row] on success; failures become status "unavailable"/"error".
     * The row is appended and the report saved either way, so a killed run keeps its partial results.
     * Returns true on success.
     */
    suspend fun record(rows: JSONArray, row: JSONObject, label: String, block: suspend (JSONObject) -> Unit): Boolean {
        val ok = try {
            block(row)
            row.put("status", "ok")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: EngineUnavailable) {
            row.put("status", "unavailable").put("reason", e.message)
            say("  → unavailable: ${e.message}")
            false
        } catch (e: Throwable) {
            row.put("status", "error").put("reason", MlKitProbe.describe(e))
            Log.e(BenchRunner.TAG, label, e)
            say("  → error: ${MlKitProbe.describe(e)}")
            false
        }
        rows.put(row)
        save()
        return ok
    }

    fun save() {
        reportFile.parentFile?.mkdirs()
        reportFile.writeText(report.toString(2))
    }

    fun say(msg: String) {
        Log.i(BenchRunner.TAG, msg)
        log(msg)
    }

    fun usageJson(u: ResourceUsage): JSONObject = JSONObject()
        .put("wallS", u.wallS)
        .put("peakRssMb", u.peakRssMb)
        .put("charging", u.charging)
        .put("chargeUsedMah", u.chargeUsedMah ?: JSONObject.NULL)
        .put("energyEstimateMwh", u.energyEstimateMwh ?: JSONObject.NULL)
        .put("thermalStatusBefore", u.thermalStatusBefore)
        .put("thermalStatusAfter", u.thermalStatusAfter)
        .put("thermalHeadroomBefore", u.thermalHeadroomBefore?.toDouble() ?: JSONObject.NULL)
        .put("thermalHeadroomAfter", u.thermalHeadroomAfter?.toDouble() ?: JSONObject.NULL)

    companion object {
        const val HEAD_CHARS = 300
        const val LOG_CHARS = 80

        fun fmt(value: Double, decimals: Int = 3): String = "%.${decimals}f".format(Locale.ROOT, value)
    }
}
