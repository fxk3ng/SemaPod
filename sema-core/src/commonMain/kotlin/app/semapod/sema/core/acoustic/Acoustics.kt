/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.acoustic

import app.semapod.ai.api.AudioFrame
import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.NoProviderException
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.skip
import app.semapod.sema.core.pipeline.stages.DecodeStage
import app.semapod.sema.core.pipeline.stages.DecodingProgress
import app.semapod.sema.core.pipeline.stages.PcmStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * The episode's sound over time (S3-01f): speech and music probability per tagger frame, and the silences. Stored
 * as the [ARTIFACT_KEY] artifact; probabilities as bytes (1/255 steps), ≈ 4 KB per 10 minutes.
 */
class Acoustics(
    val hopMs: Long,
    val frameMs: Long,
    val speech: FloatArray,
    val music: FloatArray,
    /** Stretches below [Silences.FLOOR_DB] of at least [Silences.MIN_MS], sorted. */
    val silences: List<TimeRange>,
) {
    val size get() = speech.size

    /** Middle of frame [i] on the episode's timeline. */
    fun centerMs(i: Int) = i * hopMs + frameMs / 2

    companion object {
        const val ARTIFACT_KEY = "acoustic"
        private const val BYTE = 255f
        private const val UNSIGNED = 0xFF

        @OptIn(ExperimentalEncodingApi::class)
        fun encode(a: Acoustics): String = JsonObject(
            mapOf(
                "hop" to JsonPrimitive(a.hopMs),
                "frame" to JsonPrimitive(a.frameMs),
                "speech" to JsonPrimitive(Base64.encode(bytes(a.speech))),
                "music" to JsonPrimitive(Base64.encode(bytes(a.music))),
                "silences" to JsonArray(
                    a.silences.map { JsonArray(listOf(JsonPrimitive(it.startMs), JsonPrimitive(it.endMs))) },
                ),
            ),
        ).toString()

        /** Unreadable payloads are no acoustics (the ad pass works from the transcript alone). */
        @OptIn(ExperimentalEncodingApi::class)
        fun decode(payload: String?): Acoustics? = payload?.let {
            runCatching {
                val o = Json.parseToJsonElement(it).jsonObject
                Acoustics(
                    hopMs = o.getValue("hop").jsonPrimitive.long,
                    frameMs = o.getValue("frame").jsonPrimitive.long,
                    speech = floats(Base64.decode(o.getValue("speech").jsonPrimitive.content)),
                    music = floats(Base64.decode(o.getValue("music").jsonPrimitive.content)),
                    silences = o.getValue("silences").jsonArray.map { r ->
                        val (s, e) = r.jsonArray
                        TimeRange(s.jsonPrimitive.long, e.jsonPrimitive.long)
                    },
                )
            }.getOrNull()
        }

        fun of(frames: List<AudioFrame>, hopMs: Long, frameMs: Long, silences: List<TimeRange>) = Acoustics(
            hopMs,
            frameMs,
            FloatArray(frames.size) { frames[it].speech },
            FloatArray(frames.size) { frames[it].music },
            silences,
        )

        private fun bytes(x: FloatArray) = ByteArray(x.size) { (x[it].coerceIn(0f, 1f) * BYTE).roundToInt().toByte() }

        private fun floats(b: ByteArray) = FloatArray(b.size) { (b[it].toInt() and UNSIGNED) / BYTE }
    }
}

/** Silences from the PCM: 10 ms blocks below [FLOOR_DB] (RMS, dBFS), runs of at least [MIN_MS]. */
object Silences {
    const val BLOCK_MS = 10
    const val FLOOR_DB = -45.0
    const val MIN_MS = 300L
    private const val PIECE_MS = 60_000L
    private const val DB_PER_DECADE_POWER = 10.0
    private const val TINY = 1e-12

    suspend fun of(audio: PcmSource, checkpoint: suspend () -> Unit = {}): List<TimeRange> {
        val block = audio.sampleRate * BLOCK_MS / MS_PER_S
        val out = mutableListOf<TimeRange>()
        var runStart = -1L
        var t = 0L
        while (t < audio.durationMs) {
            checkpoint()
            val end = minOf(audio.durationMs, t + PIECE_MS)
            val x = audio.read(TimeRange(t, end))
            var i = 0
            while (i + block <= x.size) {
                var sum = 0.0
                for (k in i until i + block) sum += x[k].toDouble() * x[k]
                val db = DB_PER_DECADE_POWER * log10(sum / block + TINY)
                val at = t + i.toLong() * MS_PER_S / audio.sampleRate
                if (db < FLOOR_DB) {
                    if (runStart < 0) runStart = at
                } else if (runStart >= 0) {
                    if (at - runStart >= MIN_MS) out += TimeRange(runStart, at)
                    runStart = -1
                }
                i += block
            }
            t = end
        }
        if (runStart >= 0 && audio.durationMs - runStart >= MIN_MS) out += TimeRange(runStart, audio.durationMs)
        return out
    }

    private const val MS_PER_S = 1_000
}

/**
 * Stage 1b (S3-01f, ADR-019): tags the decoded audio (YAMNet on the phone, via the router) and finds the silences.
 * Without a tagger the stage is skipped; the input hash names the tagger, so it runs once one is there.
 */
class AcousticStage(private val router: CapabilityRouter, private val pcm: PcmStore) : PipelineStage {
    override val id = StageId.ACOUSTIC
    override val version = 1

    override suspend fun inputHash(ctx: StageContext): String {
        val audio = pcm.fingerprint(ctx.episodeId) ?: throw PipelinePaused(DecodeStage.NO_AUDIO)
        val tagger = runCatching {
            router.tagger().id
        }.getOrElse { if (it is NoProviderException) "none" else throw it }
        return ctx.upstreamHash(StageId.SOURCE, extra = "audio=$audio;tagger=$tagger")
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val tagger = try {
            router.tagger()
        } catch (_: NoProviderException) {
            ctx.skip(version, inputHash, "no tagger")
            return
        }
        val bar = DecodingProgress(ctx)
        val audio = bar.open(pcm)
        val frames = tagger.tag(audio) { bar.report(it * TAG_SHARE) }
        ctx.checkpoint()
        val silences = Silences.of(audio) { ctx.checkpoint() }
        bar.report(1f)
        ctx.sem.saveArtifact(
            ctx.episodeId,
            Acoustics.ARTIFACT_KEY,
            Acoustics.encode(Acoustics.of(frames, tagger.hopMs, tagger.frameMs, silences)),
            ctx.stageRecord(tagger.id, version, inputHash),
        )
    }

    private companion object {
        const val TAG_SHARE = 0.9f
    }
}
