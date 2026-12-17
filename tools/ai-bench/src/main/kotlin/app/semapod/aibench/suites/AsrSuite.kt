/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.suites

import app.semapod.aibench.BenchContext
import app.semapod.aibench.BenchContext.Companion.fmt
import app.semapod.aibench.audio.Wav
import app.semapod.aibench.data.AsrClip
import app.semapod.aibench.data.BenchData
import app.semapod.aibench.engines.BenchAsr
import app.semapod.aibench.engines.FakeAsr
import app.semapod.aibench.engines.MlKitAsr
import app.semapod.aibench.engines.SherpaWhisperAsr
import app.semapod.aibench.metrics.ErrorRate
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** WER/CER + RTF + resources for every ASR engine × clip. */
class AsrSuite(private val ctx: BenchContext) {
    private val options = ctx.options

    suspend fun run(data: BenchData) {
        val rows = ctx.section("asr")
        for (engine in engines(data)) {
            engine.use { runEngine(it, data, rows) }
        }
    }

    private fun engines(data: BenchData): List<BenchAsr> {
        val all = if (options.useFixture) {
            listOf(FakeAsr { File(data.root, "fixture.txt").readText() })
        } else {
            val cache = ctx.android.cacheDir
            data.whisperModels.map { SherpaWhisperAsr(it, options.threads) } + mlKitVariants(cache)
        }
        return all.filter { options.wants(it.id) }
    }

    /**
     * Input variants (see MlKitAsr.Input): STREAMING from a whole file overflowed on 2026-12-05. 1× is the
     * control for "does pacing work at all"; 4× is what episode transcription would need at minimum.
     */
    private fun mlKitVariants(cache: File): List<BenchAsr> =
        listOf(MlKitAsr.Input.OneShot, MlKitAsr.Input.Paced(FAST_PACING), MlKitAsr.Input.Paced(1)).flatMap { input ->
            listOf(SpeechRecognizerOptions.Mode.MODE_BASIC, SpeechRecognizerOptions.Mode.MODE_ADVANCED)
                .map { MlKitAsr(it, cache, options.allowModelDownloads, input) }
        }

    private suspend fun runEngine(engine: BenchAsr, data: BenchData, rows: JSONArray) {
        var loadS = 0.0
        val loaded = ctx.record(
            rows,
            JSONObject().put("engine", engine.id).put("phase", "load"),
            "ASR load ${engine.id}",
        ) { row ->
            val (_, usage) = ctx.meter.measure { engine.load() }
            loadS = usage.wallS
            row.put("loadS", loadS).put("resources", ctx.usageJson(usage))
        }
        if (!loaded) return
        for (clip in data.asrClips) {
            val row = JSONObject().put(
                "engine",
                engine.id,
            ).put("clip", clip.id).put("lang", clip.lang).put("loadS", loadS)
            ctx.record(rows, row, "ASR ${engine.id}/${clip.id}") { transcribe(engine, clip, it) }
        }
    }

    private suspend fun transcribe(engine: BenchAsr, clip: AsrClip, row: JSONObject) {
        val full = Wav.read(clip.wav)
        val audio = full.head(options.maxAsrSeconds)
        ctx.say("ASR ${engine.id} on ${clip.id} (${fmt(audio.durationS, 0)} s) …")
        val (out, usage) = ctx.meter.measure { engine.transcribe(audio, clip.lang) }
        // The reference covers the whole clip; for truncated audio compare against the same leading share.
        val truncated = audio.durationS < full.durationS
        val reference = clip.reference.readText().let {
            if (truncated) leadingShare(it, audio.durationS / full.durationS) else it
        }
        val er = ErrorRate.compute(reference, out.text, clip.lang)
        val rtf = usage.wallS / audio.durationS
        row.put("audioS", audio.durationS)
            .put("referenceTruncated", truncated)
            .put("rtf", rtf)
            .put(
                "errorRate",
                JSONObject()
                    .put("unit", er.unit.name)
                    .put("rate", er.rate)
                    .put("sub", er.substitutions)
                    .put("del", er.deletions)
                    .put("ins", er.insertions)
                    .put("refTokens", er.referenceTokens),
            )
            .put("timing", out.timing.name)
            .put("timedTokens", out.tokens.size)
            .put("hypothesisHead", out.text.take(BenchContext.HEAD_CHARS))
            .put("notes", out.notes ?: JSONObject.NULL)
            .put("resources", ctx.usageJson(usage))
        ctx.say("  → ${er.unit} ER ${fmt(er.rate)}, RTF ${fmt(rtf)}, peak ${fmt(usage.peakRssMb, 0)} MB")
    }

    /** Leading share of the reference by token count; approximate, flagged as referenceTruncated in the report. */
    private fun leadingShare(reference: String, share: Double): String {
        val words = reference.split(Regex("\\s+"))
        return words.take((words.size * share).toInt().coerceAtLeast(1)).joinToString(" ")
    }

    private companion object {
        const val FAST_PACING = 4
    }
}
