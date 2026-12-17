/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.minutes

/** S0-02 "done when": the harness runs end to end on the emulator via the fake path and writes a valid report. */
@RunWith(AndroidJUnit4::class)
class FixtureBenchTest {
    @Test
    fun fakeSuitesProduceExpectedMetrics() = runTest(timeout = 2.minutes) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val suites = setOf(BenchOptions.SUITE_ASR, BenchOptions.SUITE_DIAR, BenchOptions.SUITE_LLM)
        val options = BenchOptions(suites = suites, useFixture = true)
        val report = JSONObject(BenchRunner(context, options).run().readText())

        val asr = report.getJSONArray("asr").rows().single { it.has("clip") }
        assertEquals("ok", asr.getString("status"))
        // FakeAsr drops every 10th word: 27-word reference → 2 deletions.
        assertEquals(2, asr.getJSONObject("errorRate").getInt("del"))
        assertEquals(2.0 / 27, asr.getJSONObject("errorRate").getDouble("rate"), 1e-9)

        val diar = report.getJSONArray("diarization")
        assertEquals(2, diar.length()) // threshold + oracle-N runs
        // A 100 ms shift is inside the 250 ms collar.
        assertEquals(0.0, diar.getJSONObject(0).getDouble("der"), 1e-9)

        val adRows = report.getJSONArray("llm").rows().filter { it.optString("task") == "AD_CLASSIFY" }
        assertEquals(4, adRows.size)
        assertEquals(3, adRows.count { it.getBoolean("correct") }) // the fake misses the ad without a promo code
        assertTrue(report.has("finishedAt"))
        assertTrue(report.getJSONObject("device").has("socModel"))
    }
}

private fun JSONArray.rows(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
