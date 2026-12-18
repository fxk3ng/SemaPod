/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId

/**
 * Stage 7a (S3-03c, ADR-024 §6): who each speaker is. [SpeakerNaming] weighs the publisher's labels, introductions,
 * the others addressing them, the show's [VoiceBook] and the opening against the episode's cast (CAST); what the
 * listener chose comes first. The names become the speakers' labels; the `names` artifact keeps role, source and
 * score for the confirm dialog (S3-03d). Speakers named surely ([SpeakerName.sure]) with at least
 * [SpeakerNamer.MIN_LEARN_MS] of speech teach the book their voice, replacing what this episode taught it before.
 * With speaker recognition off, speakers the publisher told apart are named from the words alone (S5-60); with
 * nobody to name it records nothing.
 */
class NamesStage(private val namer: SpeakerNamer) : PipelineStage {
    override val id = StageId.NAMES

    // 5 (S5-60): roles told by wording ("mein Gast ist", "danke für die Einladung"). 6 (S5-73): a publisher's slug
    // ("anna-berg") named as the cast member it stands for. 7 (S5-77): "Today I am here with …" is the host's.
    // No stage comes after this one.
    override val version = 7

    override suspend fun inputHash(ctx: StageContext): String = ctx.upstreamHash(
        StageId.CAST,
        StageId.DIARIZE,
        StageId.MERGE,
        extra = namer.inputs(ctx.episodeId),
    )

    override suspend fun run(ctx: StageContext, inputHash: String) {
        if (!namer.name(ctx.sem, ctx.episodeId, ctx.stageRecord(MODEL, version, inputHash))) {
            ctx.sem.saveStage(ctx.episodeId, ctx.stageRecord(OFF, version, inputHash))
        }
    }

    companion object {
        const val MODEL = "rules"
        const val OFF = "off"
    }
}
