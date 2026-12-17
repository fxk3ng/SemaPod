/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.AudioRegion
import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.RegionKind
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.pipeline.PART_DECODE
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.timed
import app.semapod.sema.core.sem.StageRecord
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Decoded episode audio for the analysis stages (Android: MediaCodec → 16 kHz mono on disk, S2-04b).
 * [open] decodes on first use and again if the files were removed, so the DECODE record never goes stale.
 */
interface PcmStore {
    /** Decoder + resampler identity, part of provenance. */
    val decoderId: String

    /**
     * Identity of the source audio (file size, mtime); null = no downloaded audio yet. It outlives the file (S5-55),
     * so stages that have heard it stay done.
     */
    suspend fun fingerprint(episodeId: Long): String?

    /** S5-26: the source audio's length in bytes, recorded as [AnalysedAudio]; null where the store can't tell. */
    suspend fun sourceBytes(episodeId: Long): Long? = null

    /** Throws [PipelinePaused] while there is no audio. */
    suspend fun open(episodeId: Long): PcmSource

    /** S5-55: whether [open] would work now; a known [fingerprint] doesn't say so. */
    suspend fun hasAudio(episodeId: Long): Boolean = true

    /** [open], reporting how far a decode it has to do got (0…1); stores that keep no decode state just open. */
    suspend fun open(episodeId: Long, onDecode: (Float) -> Unit): PcmSource = open(episodeId)

    /**
     * S3-01j: the first [untilMs] of the episode, decoded ahead of the rest where the store can (the full decode then
     * reuses it); otherwise the whole episode, cut. Ads at the head play first.
     */
    suspend fun head(episodeId: Long, untilMs: Long, onDecode: (Float) -> Unit = {}): PcmSource =
        PcmUntil(open(episodeId, onDecode), untilMs)

    /** Frees the decoded files once the pipeline no longer needs them. */
    suspend fun release(episodeId: Long)
}

/**
 * A stage's progress bar when it may have to decode first (S2-04d): a decode that happens takes the first
 * [DECODE_SHARE] of the bar, so a long decode isn't a bar standing still.
 */
class DecodingProgress(private val ctx: StageContext) {
    private var share = 0f

    suspend fun open(pcm: PcmStore): PcmSource = timed(PART_DECODE) {
        pcm.open(ctx.episodeId) { f ->
            share = DECODE_SHARE
            ctx.progress(f * DECODE_SHARE)
        }
    }

    fun report(fraction: Float) = ctx.progress(share + (1 - share) * fraction)

    companion object {
        const val DECODE_SHARE = 0.3f
    }
}

/** Stage 1: make sure decoded PCM exists. Analysis waits (pauses) until the episode is downloaded. */
class DecodeStage(private val pcm: PcmStore) : PipelineStage {
    override val id = StageId.DECODE
    override val version = 1

    override suspend fun inputHash(ctx: StageContext) =
        ctx.upstreamHash(extra = "${pcm.decoderId};${pcm.fingerprint(ctx.episodeId) ?: throw PipelinePaused(NO_AUDIO)}")

    override suspend fun run(ctx: StageContext, inputHash: String) {
        pcm.open(ctx.episodeId)
        AnalysedAudio.save(ctx, pcm, ctx.stageRecord(pcm.decoderId, version, inputHash))
    }

    companion object {
        const val NO_AUDIO = "audio not downloaded"
    }
}

/**
 * S5-26 (ADR-023): which copy of the audio the analysis heard, as its length in bytes. With dynamically inserted
 * ads every fetch can be a different file; detected ads only skip where the played copy has the same length.
 */
object AnalysedAudio {
    const val KEY = "audio_bytes"

    /** Records [stage] together with the source's length; without a length, only the stage. */
    suspend fun save(ctx: StageContext, pcm: PcmStore, stage: StageRecord) {
        val bytes = pcm.sourceBytes(ctx.episodeId)
        if (bytes == null) {
            ctx.sem.saveStage(ctx.episodeId, stage)
        } else {
            ctx.sem.saveArtifact(ctx.episodeId, KEY, bytes.toString(), stage)
        }
    }

    fun decode(payload: String?): Long? = payload?.toLongOrNull()
}

/** Stage 2: speech / music / silence regions, stored as the `vad` artifact. */
class VadStage(private val router: CapabilityRouter, private val pcm: PcmStore) : PipelineStage {
    override val id = StageId.VAD
    override val version = 1

    override suspend fun inputHash(ctx: StageContext) = ctx.upstreamHash(StageId.DECODE)

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val vad = router.vad()
        val regions = vad.regions(pcm.open(ctx.episodeId)).toList().sortedBy { it.range.startMs }
        ctx.sem.saveArtifact(ctx.episodeId, KEY, Regions.encode(regions), ctx.stageRecord(vad.id, version, inputHash))
    }

    companion object {
        const val KEY = "vad"
    }
}

/**
 * Stage 3: language per stretch of speech, stored as the `langid` artifact. Speech is grouped into windows of
 * at most [WINDOW_MS] so one call covers enough audio for a stable guess; language switches inside a window are
 * below this stage's resolution.
 */
class LangIdStage(private val router: CapabilityRouter, private val pcm: PcmStore) : PipelineStage {
    override val id = StageId.LANGID
    override val version = 1

    override suspend fun inputHash(ctx: StageContext) = ctx.upstreamHash(StageId.VAD)

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val audio = pcm.open(ctx.episodeId)
        val speech = Regions.decode(ctx.sem.artifact(ctx.episodeId, VadStage.KEY)).filter {
            it.kind == RegionKind.SPEECH
        }
        val langId = router.langId()
        val windows = speechWindows(speech.map { it.range }, WINDOW_MS).map { w ->
            ctx.checkpoint()
            LangWindow(w, langId.detect(audio, w))
        }
        ctx.sem.saveArtifact(
            ctx.episodeId,
            KEY,
            LangWindow.encode(windows),
            ctx.stageRecord(langId.id, version, inputHash),
        )
    }

    companion object {
        const val KEY = "langid"
        const val WINDOW_MS = 30_000L

        /** Consecutive speech ranges packed into windows no longer than [maxMs]; long ranges are split. */
        fun speechWindows(speech: List<TimeRange>, maxMs: Long): List<TimeRange> {
            val out = mutableListOf<TimeRange>()
            var start = -1L
            var end = -1L
            fun flush() {
                if (start >= 0) out += TimeRange(start, end)
                start = -1
            }
            speech.sortedBy { it.startMs }.forEach { r ->
                var s = r.startMs
                while (s < r.endMs) {
                    if (start < 0) start = s
                    val e = minOf(r.endMs, start + maxMs)
                    end = e
                    s = e
                    if (end - start >= maxMs) flush()
                }
            }
            flush()
            return out
        }
    }
}

data class LangWindow(val range: TimeRange, val lang: LanguageTag) {
    companion object {
        fun encode(windows: List<LangWindow>): String = JsonArray(
            windows.map {
                JsonArray(
                    listOf(
                        JsonPrimitive(it.range.startMs),
                        JsonPrimitive(it.range.endMs),
                        JsonPrimitive(it.lang.value),
                    ),
                )
            },
        ).toString()

        fun decode(text: String?): List<LangWindow> = text?.let {
            Json.parseToJsonElement(it).jsonArray.map { e ->
                val a = e.jsonArray
                LangWindow(
                    TimeRange(a[0].jsonPrimitive.long, a[1].jsonPrimitive.long),
                    LanguageTag.of(a[2].jsonPrimitive.content),
                )
            }
        }.orEmpty()

        /** The language covering most of [range]; null when no window overlaps it. */
        fun dominant(windows: List<LangWindow>, range: TimeRange): LanguageTag? = windows
            .filter { it.range.overlaps(range) }
            .groupBy { it.lang }
            .maxByOrNull { (_, ws) ->
                ws.sumOf {
                    minOf(it.range.endMs, range.endMs) -
                        maxOf(it.range.startMs, range.startMs)
                }
            }
            ?.key
    }
}

internal object Regions {
    fun encode(regions: List<AudioRegion>): String = JsonArray(
        regions.map {
            JsonArray(
                listOf(JsonPrimitive(it.range.startMs), JsonPrimitive(it.range.endMs), JsonPrimitive(it.kind.name)),
            )
        },
    ).toString()

    fun decode(text: String?): List<AudioRegion> = text?.let {
        Json.parseToJsonElement(it).jsonArray.map { e ->
            val a = e.jsonArray
            AudioRegion(
                TimeRange(a[0].jsonPrimitive.long, a[1].jsonPrimitive.long),
                RegionKind.valueOf(a[2].jsonPrimitive.content),
            )
        }
    }.orEmpty()
}
