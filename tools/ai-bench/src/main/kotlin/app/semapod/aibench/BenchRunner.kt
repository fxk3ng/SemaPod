/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench

import android.content.Context
import app.semapod.aibench.data.BenchData
import app.semapod.aibench.data.Fixture
import app.semapod.aibench.engines.SherpaDiarizer
import app.semapod.aibench.probe.DeviceProbe
import app.semapod.aibench.probe.MlKitProbe
import app.semapod.aibench.suites.AsrSuite
import app.semapod.aibench.suites.DiarizationSuite
import app.semapod.aibench.suites.LlmSuite
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BenchOptions(
    val suites: Set<String> = setOf(SUITE_PROBE, SUITE_ASR, SUITE_DIAR, SUITE_LLM),
    /** Engine-id substrings to run; empty = all. */
    val engines: Set<String> = emptySet(),
    val useFixture: Boolean = false,
    val threads: Int = DEFAULT_THREADS,
    val maxAsrSeconds: Double = DEFAULT_MAX_ASR_S,
    val allowModelDownloads: Boolean = false,
    val llmBackends: List<String> = listOf("CPU", "GPU", "GOOGLE_TENSOR", "NPU"),
    /** Clustering thresholds to sweep for unknown speaker count; the oracle-N run happens once per clip. */
    val diarThresholds: List<Float> = listOf(SherpaDiarizer.DEFAULT_THRESHOLD),
) {
    fun wants(engineId: String): Boolean = engines.isEmpty() || engines.any { engineId.contains(it, ignoreCase = true) }

    companion object {
        const val SUITE_PROBE = "probe"
        const val SUITE_ASR = "asr"
        const val SUITE_DIAR = "diar"
        const val SUITE_LLM = "llm"
        const val DEFAULT_THREADS = 4
        const val DEFAULT_MAX_ASR_S = 600.0
    }
}

/**
 * Runs the selected suites and writes one JSON report to
 * <external files>/results/bench-<timestamp>.json (rewritten after every row).
 */
class BenchRunner(
    private val android: Context,
    private val options: BenchOptions,
    private val log: (String) -> Unit = {},
) {
    private val report = JSONObject()
    val reportFile: File = File(android.getExternalFilesDir(null), "results/bench-${stamp()}.json")

    suspend fun run(): File {
        val ctx = BenchContext(android, options, report, reportFile, log)
        val data = loadData(ctx)
        report.put("schema", REPORT_SCHEMA)
            .put("startedAt", stamp())
            .put("options", optionsJson())
            .put("device", DeviceProbe.probe(android))
        ctx.save()
        if (BenchOptions.SUITE_PROBE in options.suites) probe(ctx)
        if (data != null) {
            if (BenchOptions.SUITE_ASR in options.suites) AsrSuite(ctx).run(data)
            if (BenchOptions.SUITE_DIAR in options.suites) DiarizationSuite(ctx).run(data)
            if (BenchOptions.SUITE_LLM in options.suites) LlmSuite(ctx).run(data)
        }
        report.put("finishedAt", stamp())
        ctx.save()
        ctx.say("Report: $reportFile")
        return reportFile
    }

    private fun loadData(ctx: BenchContext): BenchData? {
        val llmCases = android.assets.open("llm_cases.json").bufferedReader().use { it.readText() }
        val root = benchRoot(android)
        return when {
            options.useFixture -> Fixture.create(File(android.cacheDir, "fixture"), llmCases)

            File(root, "manifest.json").isFile -> BenchData.load(root, llmCases)

            else -> {
                ctx.say("No readable manifest at $root. Push bench data (DEVICE_TESTS DT-001) or use the fixture.")
                null
            }
        }
    }

    private fun optionsJson() = JSONObject()
        .put("suites", JSONArray(options.suites.sorted()))
        .put("engines", JSONArray(options.engines.sorted()))
        .put("fixture", options.useFixture)
        .put("threads", options.threads)
        .put("maxAsrSeconds", options.maxAsrSeconds)
        .put("llmBackends", JSONArray(options.llmBackends))
        .put("diarThresholds", JSONArray(options.diarThresholds.map { it.toDouble() }))

    private suspend fun probe(ctx: BenchContext) {
        ctx.say("Probing AICore / Gemini Nano …")
        val prompt = MlKitProbe.probePrompt()
        ctx.say("Probing ML Kit speech (8 locales × basic/advanced) …")
        val speech = MlKitProbe.probeSpeech()
        report.put("probe", JSONObject().put("prompt", prompt).put("speech", speech))
        ctx.save()
        ctx.say("Probe: prompt=${prompt.join(" | ")}")
    }

    companion object {
        const val TAG = "SemaBench"
        const val REPORT_SCHEMA = 1

        /**
         * Internal files/bench (filled via `run-as` + tar, see prepare_bench_data.py --push) is preferred:
         * on Android 13+ files adb pushes into Android/data/<pkg> stay owned by shell and the app can't read them.
         */
        fun benchRoot(context: Context): File {
            val internal = File(context.filesDir, "bench")
            val external = File(context.getExternalFilesDir(null), "bench")
            val useExternal = !File(internal, "manifest.json").isFile && File(external, "manifest.json").canRead()
            return if (useExternal) external else internal
        }

        private fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
    }
}
