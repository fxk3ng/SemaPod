/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.suites

import app.semapod.aibench.BenchContext
import app.semapod.aibench.BenchContext.Companion.fmt
import app.semapod.aibench.data.BenchData
import app.semapod.aibench.data.LlmCase
import app.semapod.aibench.data.LlmTask
import app.semapod.aibench.engines.BenchLlm
import app.semapod.aibench.engines.FakeLlm
import app.semapod.aibench.engines.GeminiNanoLlm
import app.semapod.aibench.engines.LiteRtLmLlm
import app.semapod.aibench.engines.Prompts
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Latency, TTFT, throughput, JSON validity and ad-classification accuracy per LLM engine/backend × case. */
class LlmSuite(private val ctx: BenchContext) {
    suspend fun run(data: BenchData) {
        val rows = ctx.section("llm")
        for (engine in engines(data)) {
            engine.use { runEngine(it, data, rows) }
        }
    }

    private fun engines(data: BenchData): List<BenchLlm> {
        val all = if (ctx.options.useFixture) {
            listOf(FakeLlm())
        } else {
            val libDir = ctx.android.applicationInfo.nativeLibraryDir
            listOf<BenchLlm>(GeminiNanoLlm(ctx.options.allowModelDownloads)) + data.llmModels.flatMap { m ->
                ctx.options.llmBackends
                    .filter { m.backends.isEmpty() || it in m.backends }
                    .map { LiteRtLmLlm(m, it, libDir, ctx.android.cacheDir) }
            }
        }
        return all.filter { ctx.options.wants(it.id) }
    }

    private suspend fun runEngine(engine: BenchLlm, data: BenchData, rows: JSONArray) {
        val base = JSONObject()
        ctx.say("LLM ${engine.id}: loading …")
        val loaded = ctx.record(
            rows,
            JSONObject().put("engine", engine.id).put("phase", "load"),
            "LLM load ${engine.id}",
        ) { row ->
            val (model, usage) = ctx.meter.measure { engine.load() }
            val limit = runCatching { engine.maxInputTokens() }.getOrNull()
            base.put("model", model).put("loadS", usage.wallS).put("loadPeakRssMb", usage.peakRssMb).put(
                "maxInputTokens",
                limit ?: JSONObject.NULL,
            )
            row.put("model", model).put("loadS", usage.wallS).put("resources", ctx.usageJson(usage))
        }
        if (!loaded) return
        for (case in data.llmCases) {
            val row = JSONObject(
                base.toString(),
            ).put("engine", engine.id).put("case", case.id).put("lang", case.lang).put("task", case.task.name)
            ctx.record(rows, row, "LLM ${engine.id}/${case.id}") { generate(engine, case, it) }
        }
    }

    private suspend fun generate(engine: BenchLlm, case: LlmCase, row: JSONObject) {
        val (out, usage) = ctx.meter.measure { engine.generate(Prompts.build(case), Prompts.MAX_OUTPUT_TOKENS) }
        val json = Prompts.parseJson(out.text)
        row.put("latencyS", out.latencyS)
            .put("ttftS", out.timeToFirstTokenS ?: JSONObject.NULL)
            .put("promptTokens", out.promptTokens ?: JSONObject.NULL)
            .put("prefillTps", out.prefillTokensPerS ?: JSONObject.NULL)
            .put("decodeTps", out.decodeTokensPerS ?: JSONObject.NULL)
            .put("decodeTokens", out.decodeTokens ?: JSONObject.NULL)
            .put("channelChars", JSONObject(out.channelChars))
            .put("validJson", json != null)
            .put("output", out.text.take(BenchContext.HEAD_CHARS))
            .put("resources", ctx.usageJson(usage))
        when (case.task) {
            LlmTask.AD_CLASSIFY -> row.put("correct", json?.optString("label")?.lowercase(Locale.ROOT) == case.expected)

            LlmTask.CHAPTER_TITLE -> {
                val title = json?.optString("title")
                row.put("title", title ?: JSONObject.NULL).put(
                    "titleWords",
                    title?.split(' ')?.count { it.isNotBlank() } ?: JSONObject.NULL,
                )
            }
        }
        ctx.say("  ${case.id}: ${fmt(out.latencyS, 2)} s → ${out.text.take(BenchContext.LOG_CHARS).replace('\n', ' ')}")
    }
}
