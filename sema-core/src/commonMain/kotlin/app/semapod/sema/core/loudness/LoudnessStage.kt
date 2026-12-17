/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.loudness

import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.DecodeStage
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.sem.SemWord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** What playback needs to align an episode (S3-05): the speakers' loudness, the episode's, and the turns. */
data class EpisodeLoudness(val episodeLufs: Double?, val speakers: Map<String, SpeakerLevel>, val turns: List<Turn>) {
    fun curve(targetLufs: Double = LoudnessPlan.DEFAULT_TARGET_LUFS): GainCurve =
        LoudnessPlan.curve(turns, speakers, episodeLufs, targetLufs)

    companion object {
        const val ARTIFACT_KEY = "loudness"

        fun encode(l: EpisodeLoudness): String = JsonObject(
            mapOf(
                "episode" to (l.episodeLufs?.let(::JsonPrimitive) ?: JsonNull),
                "speakers" to JsonObject(
                    l.speakers.mapValues { (_, v) ->
                        JsonArray(listOf(JsonPrimitive(v.lufs), JsonPrimitive(v.seconds)))
                    },
                ),
                "turns" to JsonArray(
                    l.turns.map {
                        JsonArray(listOf(JsonPrimitive(it.startMs), JsonPrimitive(it.endMs), JsonPrimitive(it.speaker)))
                    },
                ),
            ),
        ).toString()

        /** Unreadable payloads are no alignment rather than a playback error. */
        fun decode(payload: String): EpisodeLoudness? = runCatching {
            val o = Json.parseToJsonElement(payload).jsonObject
            EpisodeLoudness(
                episodeLufs = o["episode"]?.takeIf { it != JsonNull }?.jsonPrimitive?.doubleOrNull,
                speakers = o.getValue("speakers").jsonObject.mapValues { (_, v) ->
                    val (lufs, seconds) = v.jsonArray
                    SpeakerLevel(lufs.jsonPrimitive.double, seconds.jsonPrimitive.double)
                },
                turns = o.getValue("turns").jsonArray.map { t ->
                    val (s, e, who) = t.jsonArray
                    Turn(s.jsonPrimitive.long, e.jsonPrimitive.long, who.jsonPrimitive.content)
                },
            )
        }.getOrNull()
    }
}

/** Speaker turns from the transcript: consecutive words of one speaker, a pause of [MAX_PAUSE_MS] at most. */
object Turns {
    const val MAX_PAUSE_MS = 2_000L

    /** The diarized speaker, else the publisher's label; words with neither make no turns. */
    fun of(words: List<SemWord>): List<Turn> {
        val out = mutableListOf<Turn>()
        words.sortedBy { it.startMs }.forEach { w ->
            val who = w.speakerId ?: w.sourceSpeaker ?: return@forEach
            val last = out.lastOrNull()
            if (last != null && last.speaker == who && w.startMs - last.endMs <= MAX_PAUSE_MS) {
                out[out.lastIndex] = last.copy(endMs = maxOf(last.endMs, w.endMs))
            } else {
                out += Turn(w.startMs, w.endMs, who)
            }
        }
        return out
    }
}

/**
 * Stage 12 (S3-05): measures the decoded audio per speaker (BS.1770-4 at the analysis rate, [LoudnessPlan]) and
 * stores the levels and turns as the [EpisodeLoudness.ARTIFACT_KEY] artifact. Playback turns them into a gain
 * curve with the listener's target. Without speaker labels only the episode's loudness is known.
 */
class LoudnessStage(private val pcm: PcmStore) : PipelineStage {
    override val id = StageId.LOUDNESS
    override val version = 1

    override suspend fun inputHash(ctx: StageContext): String {
        val audio = pcm.fingerprint(ctx.episodeId) ?: throw PipelinePaused(DecodeStage.NO_AUDIO)
        return ctx.upstreamHash(StageId.SOURCE, StageId.SYNC, StageId.ASR, StageId.MERGE, extra = "audio=$audio")
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val turns = Turns.of(ctx.sem.load(ctx.episodeId).words)
        val bar = app.semapod.sema.core.pipeline.stages.DecodingProgress(ctx)
        val audio = bar.open(pcm)
        val meter = Bs1770.Meter(audio.sampleRate)
        var t = 0L
        while (t < audio.durationMs) {
            ctx.checkpoint()
            val end = minOf(audio.durationMs, t + PIECE_MS)
            meter.add(audio.read(TimeRange(t, end)))
            bar.report(end.toFloat() / audio.durationMs)
            t = end
        }
        val (levels, episode) = LoudnessPlan.measure(meter.subBlocks(), turns)
        ctx.sem.saveArtifact(
            ctx.episodeId,
            EpisodeLoudness.ARTIFACT_KEY,
            EpisodeLoudness.encode(EpisodeLoudness(episode, levels, turns.filter { it.speaker in levels })),
            ctx.stageRecord(MODEL, version, inputHash),
        )
    }

    private companion object {
        const val MODEL = "bs1770"
        const val PIECE_MS = 60_000L
    }
}
