/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.sem.StageRecord

/**
 * Stage 4c (S3-03b, Felix 2026-12-11): who hosts this episode and who is a guest, read by [CastReader]. The result
 * ([EpisodeCast.KEY]) sets the people's roles on the episode page and in speaker naming. v3 knows where a show's
 * titles name its guests (S5-53).
 */
class CastStage(private val reader: CastReader) : PipelineStage {
    override val id = StageId.CAST
    override val version = VERSION

    /** The opening's presenters count only where there are some (S5-60): the other casts stay as they are. */
    override suspend fun inputHash(ctx: StageContext): String {
        val spoken = spoken(ctx).takeIf { it.isNotEmpty() }
            ?.let { ";opening${SpokenOpening.RULES}=${it.joinToString("|")}" }.orEmpty()
        return ctx.upstreamHash(extra = reader.inputs(ctx.episodeId) + spoken)
    }

    private suspend fun spoken(ctx: StageContext) = reader.spoken(ctx.episodeId, ctx.sem.load(ctx.episodeId).words)

    /**
     * A cast of version 4 stays (S5-60): version 5 only adds "<host> und X sprechen" as a guest cue, too little to
     * ask the language model again for every analysed episode.
     */
    override suspend fun keeps(ctx: StageContext, stored: StageRecord): Boolean =
        stored.stageVersion == KEPT && stored.inputHash == inputHash(ctx)

    override suspend fun run(ctx: StageContext, inputHash: String) {
        var modelId = "rules"
        val cast = reader.read(ctx.episodeId, spoken = spoken(ctx)) { modelId = "llm:$it" }
        ctx.sem.saveArtifact(
            ctx.episodeId,
            EpisodeCast.KEY,
            cast.encode(),
            ctx.stageRecord(modelId, version, inputHash),
        )
    }

    companion object {
        // 6 (S5-75): only a name's first or last word ties it to the show title ("show name"). 7 (S5-77): guests
        // the notes name after "meets with", "sits down with", "chats with". 8: also "<host> meets with X", as the
        // cast reads it (the candidates alone made X a weak hint).
        const val VERSION = 8
        private const val KEPT = 4
    }
}
