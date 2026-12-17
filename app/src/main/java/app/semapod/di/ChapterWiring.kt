/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.ai.api.CapabilityRouter
import app.semapod.analysis.TuningSettings
import app.semapod.sema.core.chapters.ChapterStage
import app.semapod.sema.core.chapters.EmbedStage
import app.semapod.sema.core.chapters.PublisherChaptersSource
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.stages.MergeStage
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.summary.SummaryStage
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.llm.RoomLlmCache
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/**
 * S2-12: the phone makes its own chapters. MERGE turns ASR's words into utterances with their speakers (DIARIZE,
 * opt-in: SpeakerWiring), EMBED embeds ~10 s blocks (the router's lexical fallback without a neural embedder),
 * CHAPTERS places boundaries by TextTiling with a Gemini Nano check, SUMMARIES titles them. Publisher chapters still
 * win.
 * They run after ADS (StageId order), so the ad skipper never waits for them.
 */
@Module
@InstallIn(SingletonComponent::class)
object ChapterWiring {
    @Provides
    @IntoSet
    fun mergeStage(): PipelineStage = MergeStage()

    @Provides
    @IntoSet
    fun embedStage(router: CapabilityRouter): PipelineStage = EmbedStage(router)

    @Provides
    @IntoSet
    fun chapterStage(router: CapabilityRouter, db: SemaPodDatabase, tuning: TuningSettings): PipelineStage =
        ChapterStage(llm(router, db), publisherChapters(db), verify = { tuning.tuning().checkChapters })

    @Provides
    @IntoSet
    fun summaryStage(router: CapabilityRouter, db: SemaPodDatabase): PipelineStage =
        SummaryStage(llm(router, db), publisherChapters(db))

    private fun llm(router: CapabilityRouter, db: SemaPodDatabase) =
        LlmRunner(router, RoomLlmCache(db.llmCacheDao(), System::currentTimeMillis))

    private fun publisherChapters(db: SemaPodDatabase) = PublisherChaptersSource { id ->
        db.publisherDao().chapters(id).map {
            Chapter(it.startMs, it.endMs, it.title, ChapterSource.PUBLISHER, toc = it.toc)
        }
    }
}
