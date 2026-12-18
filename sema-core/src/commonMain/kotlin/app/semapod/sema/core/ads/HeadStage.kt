/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.pipeline.PART_DECODE
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.AnalysedAudio
import app.semapod.sema.core.pipeline.stages.AsrStage
import app.semapod.sema.core.pipeline.stages.DecodeStage
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.pipeline.timed
import app.semapod.sema.core.sem.StageRecord

/**
 * Stage 1a (S3-01j, ADR-019): the episode's head before the rest of it is decoded, so the skipper has the pre-roll
 * while the listener starts the episode right after the download.
 * 1. Decodes the first [HEAD_MS] ([PcmStore.head]; the full decode reuses it).
 * 2. Scans it against the remembered spots and hands the hits to the early ad pass: known pre-rolls, seconds in.
 * 3. Recognises its first minutes fast ([AsrStage.head], stored as ASR's chunks) with early ad passes: unknown
 *    pre-rolls.
 *
 * The hits are stored under a SPOTS record that never matches, so SPOTS still scans the whole episode later.
 */
class HeadStage(
    private val pcm: PcmStore,
    private val library: SpotLibrary,
    private val asr: AsrStage,
    private val early: EarlyAds?,
) : PipelineStage {
    override val id = StageId.HEAD
    override val version = 1

    override suspend fun inputHash(ctx: StageContext): String {
        val audio = pcm.fingerprint(ctx.episodeId) ?: throw PipelinePaused(DecodeStage.NO_AUDIO)
        val prints = if (library.hasPrints(ctx.episodeId)) "some" else "none"
        return hash(ctx, audio, prints)
    }

    /**
     * S5-77: once ADS has searched the whole episode, the show's library gaining its first prints is no reason to
     * look at the head again: SPOTS scans the whole episode for them, and the early pass would put ADS back to
     * "early" and make it search again.
     */
    override suspend fun keeps(ctx: StageContext, stored: StageRecord): Boolean {
        val ads = ctx.record(StageId.ADS)?.modelId
        val audio = pcm.fingerprint(ctx.episodeId)
        return stored.stageVersion == version && ads != null && !ads.startsWith(AdStage.EARLY) && audio != null &&
            listOf("some", "none").any { stored.inputHash == hash(ctx, audio, it) }
    }

    private suspend fun hash(ctx: StageContext, audio: String, prints: String) =
        ctx.upstreamHash(StageId.SOURCE, extra = "audio=$audio;library=$prints;head=$HEAD_MS")

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val head = timed(PART_DECODE) { pcm.head(ctx.episodeId, HEAD_MS) { ctx.progress(it * DECODE_SHARE) } }
        val prints = library.prints(ctx.episodeId)
        val parts = mutableListOf<String>()
        if (prints.isNotEmpty()) {
            val hits = SpotPrints.scan(Landmarks.of(head) { ctx.checkpoint() }, prints)
            val record = ctx.recordFor(StageId.SPOTS, "landmarks:head", SpotStage.VERSION, HEAD_HASH)
            ctx.sem.saveArtifact(ctx.episodeId, SpotPrints.HITS_KEY, SpotPrints.encodeHits(hits), record)
            early?.run(ctx, emptyList())
            parts += "spots"
        }
        ctx.ready() // the rest can be decoded while the recognizer works through the first minutes (S5-42)
        val first = TimeRange(0, minOf(head.durationMs, AdRegions.EDGE_MS))
        if (asr.ahead(ctx, head, first, whole = head.durationMs < HEAD_MS)) parts += "asr"
        val model = parts.joinToString("+").ifEmpty { "skip:nothing" }
        AnalysedAudio.save(ctx, pcm, ctx.stageRecord(model, version, inputHash))
    }

    companion object {
        /** The first ten minutes: one segment of the parallel decode, and where pre-rolls end. */
        const val HEAD_MS = 601_000L

        /** Input hash of the head's SPOTS record: never a real one. */
        const val HEAD_HASH = "head"
        private const val DECODE_SHARE = 0.3f
    }
}
