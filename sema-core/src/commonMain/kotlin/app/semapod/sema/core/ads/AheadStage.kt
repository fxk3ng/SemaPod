/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.AnalysedAudio
import app.semapod.sema.core.pipeline.stages.AsrStage
import app.semapod.sema.core.pipeline.stages.DecodeStage
import app.semapod.sema.core.pipeline.stages.PcmStore

/**
 * Look-ahead (S5-27b, ADR-023): a streamed episode's cached start, analysed while it is being listened to, so ads
 * ahead of the listener are known before they play. [pcm] holds the stream from its first byte as far as it is
 * fetched; each run covers what came in since the last one ([UNTIL_KEY]), a little before it for what straddles.
 * 1. Scans the new part against the remembered spots; the hits join the earlier ones.
 * 2. Recognises the new part fast ([AsrStage.ahead]), stored as ASR's chunks, with early ad passes.
 *
 * It is HEAD's work over a longer start, so it records as HEAD: once the file is complete, the pipeline's own HEAD
 * finds another input and runs again on the whole file, and ASR reuses the windows recognised here. The analysed
 * length is the stream's (`sourceBytes`), so S5-26's guard lets these ads skip in the copy that is playing.
 */
class AheadStage(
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
        return ctx.upstreamHash(StageId.SOURCE, extra = "ahead;audio=$audio;library=$prints")
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val audio = pcm.open(ctx.episodeId)
        val done = ctx.sem.artifact(ctx.episodeId, UNTIL_KEY)?.toLongOrNull() ?: 0L
        val from = (done - OVERLAP_MS).coerceIn(0, audio.durationMs)
        val prints = library.prints(ctx.episodeId)
        val parts = mutableListOf<String>()
        if (prints.isNotEmpty() && from < audio.durationMs) {
            val fresh = SpotPrints.scan(
                Landmarks.of(audio, TimeRange(from, audio.durationMs)) {
                    ctx.checkpoint()
                },
                prints,
            )
                .map { it.copy(startMs = it.startMs + from, endMs = it.endMs + from) }
            val earlier = SpotPrints.decodeHits(ctx.sem.artifact(ctx.episodeId, SpotPrints.HITS_KEY))
            val record = ctx.recordFor(StageId.SPOTS, "landmarks:ahead", SpotStage.VERSION, HeadStage.HEAD_HASH)
            ctx.sem.saveArtifact(
                ctx.episodeId,
                SpotPrints.HITS_KEY,
                SpotPrints.encodeHits(merge(earlier, fresh)),
                record,
            )
            early?.run(ctx, emptyList())
            parts += "spots"
        }
        if (asr.ahead(ctx, audio, TimeRange(from, audio.durationMs))) parts += "asr"
        val record = ctx.stageRecord("ahead:" + parts.joinToString("+").ifEmpty { "nothing" }, version, inputHash)
        ctx.sem.saveArtifact(ctx.episodeId, UNTIL_KEY, audio.durationMs.toString(), record)
        AnalysedAudio.save(ctx, pcm, record)
    }

    companion object {
        /** How far into the stream the look-ahead has analysed, in ms. */
        const val UNTIL_KEY = "ahead:until_ms"

        /** Scanned again before where the last run stopped: a spot cut by the end of the cached part is whole now. */
        const val OVERLAP_MS = 90_000L

        /**
         * [earlier] hits and [fresh] ones from a scan that overlaps them: where the two cover the same stretch of the
         * same spot, the one with more agreeing landmarks stays (it saw more of the spot).
         */
        fun merge(earlier: List<SpotHit>, fresh: List<SpotHit>): List<SpotHit> {
            fun same(a: SpotHit, b: SpotHit) = a.sponsor == b.sponsor && a.startMs < b.endMs && b.startMs < a.endMs
            val kept = earlier.filter { e -> fresh.none { f -> same(e, f) && f.hits >= e.hits } }
            val added = fresh.filter { f -> kept.none { e -> same(e, f) } }
            return (kept + added).sortedBy { it.startMs }
        }
    }
}
