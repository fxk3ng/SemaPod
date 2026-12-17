/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.suites

import app.semapod.aibench.BenchContext
import app.semapod.aibench.BenchContext.Companion.fmt
import app.semapod.aibench.audio.PcmAudio
import app.semapod.aibench.audio.Wav
import app.semapod.aibench.data.BenchData
import app.semapod.aibench.data.DiarClip
import app.semapod.aibench.engines.BenchDiarizer
import app.semapod.aibench.engines.FakeDiarizer
import app.semapod.aibench.engines.SherpaDiarizer
import app.semapod.aibench.metrics.DerResult
import app.semapod.aibench.metrics.Rttm
import app.semapod.aibench.metrics.Turn
import org.json.JSONArray
import org.json.JSONObject

/**
 * DER (collar 0.25 s, overlap scored) + RTF per clip: one run per clustering threshold (speaker count unknown,
 * the production case) plus one oracle-N run that bounds what better clustering could reach.
 */
class DiarizationSuite(private val ctx: BenchContext) {
    suspend fun run(data: BenchData) {
        val rows = ctx.section("diarization")
        for (clip in data.diarClips) {
            val reference = Rttm.crop(Rttm.parse(clip.rttm.readText()), clip.maxSeconds)
            val refSpeakers = reference.map { it.speaker }.distinct().size
            val audio = Wav.read(clip.wav).head(clip.maxSeconds)
            engines(data, reference).forEachIndexed { i, engine ->
                engine.use {
                    // Thresholded run for every engine; the oracle run doesn't depend on the threshold, so once.
                    val modes = if (i == 0) listOf(0, refSpeakers) else listOf(0)
                    for (oracle in modes) runOnce(engine, clip, audio, reference, oracle, rows)
                }
            }
        }
    }

    private fun engines(data: BenchData, reference: List<Turn>): List<BenchDiarizer> {
        val all = when {
            ctx.options.useFixture -> listOf(FakeDiarizer(reference))

            data.diarModels != null -> ctx.options.diarThresholds.map {
                SherpaDiarizer(data.diarModels, ctx.options.threads, it)
            }

            else -> emptyList()
        }
        return all.filter { ctx.options.wants(it.id) }
    }

    @Suppress("LongParameterList") // one bench row needs all of these; a holder class would only rename them
    private suspend fun runOnce(
        engine: BenchDiarizer,
        clip: DiarClip,
        audio: PcmAudio,
        reference: List<Turn>,
        oracle: Int,
        rows: JSONArray,
    ) {
        val threshold = (engine as? SherpaDiarizer)?.threshold?.takeIf { oracle <= 0 }
        val row = JSONObject()
            .put("engine", engine.id)
            .put("clip", clip.id)
            .put("oracleSpeakers", oracle)
            .put("threshold", threshold?.toDouble() ?: JSONObject.NULL)
        ctx.record(rows, row, "Diarization ${engine.id}/${clip.id}") {
            val mode = if (oracle > 0) "oracle N=$oracle" else "threshold ${threshold ?: "-"}"
            ctx.say("Diarization ${engine.id} on ${clip.id} ($mode) …")
            val (hyp, usage) = ctx.meter.measure { engine.diarize(audio, oracle) }
            val der = DerResult.compute(reference, hyp, collarS = COLLAR_S)
            val rtf = usage.wallS / audio.durationS
            it.put("audioS", audio.durationS)
                .put("rtf", rtf)
                .put("der", der.der)
                .put("missS", der.missS)
                .put("falseAlarmS", der.falseAlarmS)
                .put("confusionS", der.confusionS)
                .put("scoredS", der.scoredS)
                .put("refSpeakers", der.refSpeakers)
                .put("hypSpeakers", der.hypSpeakers)
                .put("collarS", COLLAR_S)
                .put("resources", ctx.usageJson(usage))
            ctx.say("  → DER ${fmt(der.der)} (${der.hypSpeakers}/${der.refSpeakers} spk), RTF ${fmt(rtf)}")
        }
    }

    private companion object {
        const val COLLAR_S = 0.25
    }
}
