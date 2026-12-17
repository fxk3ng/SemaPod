/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import android.util.Log
import app.semapod.ai.api.CapabilityRouter
import app.semapod.analysis.AheadStages
import app.semapod.analysis.StreamAudioCopies
import app.semapod.analysis.TuningSettings
import app.semapod.player.download.AnalysisDownloads
import app.semapod.player.library.EpisodeAudioFile
import app.semapod.player.library.PublisherImporter
import app.semapod.sema.analysis.EpisodeAudio
import app.semapod.sema.core.acoustic.AcousticStage
import app.semapod.sema.core.ads.AdMemory
import app.semapod.sema.core.ads.AdStage
import app.semapod.sema.core.ads.AheadStage
import app.semapod.sema.core.ads.EarlyAds
import app.semapod.sema.core.ads.HeadStage
import app.semapod.sema.core.ads.PrintStage
import app.semapod.sema.core.ads.ReadPrints
import app.semapod.sema.core.ads.ShowAdMemory
import app.semapod.sema.core.ads.SpotLibrary
import app.semapod.sema.core.ads.SpotPrints
import app.semapod.sema.core.ads.SpotStage
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.PublisherTranscriptSource
import app.semapod.sema.core.pipeline.SourceInput
import app.semapod.sema.core.pipeline.SourceStage
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.AsrStage
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.pipeline.stages.SyncStage
import app.semapod.sema.core.publisher.PublisherTranscript
import app.semapod.sema.core.publisher.SpeakerLabel
import app.semapod.sema.core.publisher.TranscriptSegment
import app.semapod.sema.core.tuning.AdSearch
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.llm.RoomLlmCache
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.io.File
import java.io.IOException

/** Analysis stages that need app-level pieces (S2-03: the publisher importer from S1-07). */
@Module
@InstallIn(SingletonComponent::class)
object AnalysisWiring {
    @Provides
    @IntoSet
    fun sourceStage(source: PublisherTranscriptSource): PipelineStage = SourceStage(source)

    // No DECODE stage: the stages decode on first use (PcmStore.open). ACOUSTIC runs first, so every analysed
    // episode is decoded now, even one with a publisher transcript and no recognizer (ADR-019: ads first).

    /** S3-01f: speech/music per frame and the silences, from which the ad stage takes break edges. */
    @Provides
    @IntoSet
    fun acousticStage(router: CapabilityRouter, pcm: PcmStore): PipelineStage = AcousticStage(router, pcm)

    /** S3-01g: spots skipped in the 100 newest analysed episodes, of any show, heard again. */
    @Provides
    @IntoSet
    fun spotStage(pcm: PcmStore, db: SemaPodDatabase): PipelineStage = SpotStage(pcm, AdWiring.spotLibrary(db))

    /**
     * S3-01j: the head before the rest is decoded: remembered spots and a fast transcript of the first minutes, with
     * early ad passes, so pre-rolls are skippable shortly after the download.
     */
    @Provides
    @IntoSet
    fun headStage(
        router: CapabilityRouter,
        pcm: PcmStore,
        source: PublisherTranscriptSource,
        db: SemaPodDatabase,
        tuning: TuningSettings,
    ): PipelineStage {
        val ads = AdWiring.ads(router, db)
        val early = EarlyAds { ctx, words -> ads.early(ctx, words) }
        return HeadStage(pcm, AdWiring.spotLibrary(db), AdWiring.asr(router, pcm, source, db, tuning), early)
    }

    /** S5-27b: the look-ahead over a stream's cached start, with the same spot memory, recognizer and ad pass. */
    @Provides
    fun aheadStages(
        router: CapabilityRouter,
        source: PublisherTranscriptSource,
        db: SemaPodDatabase,
        tuning: TuningSettings,
    ): AheadStages = AheadStages { pcm ->
        val ads = AdWiring.ads(router, db)
        val early = EarlyAds { ctx, words -> ads.early(ctx, words) }
        AheadStage(pcm, AdWiring.spotLibrary(db), AdWiring.asr(router, pcm, source, db, tuning), early)
    }

    /** S3-01g: prints of the spots this episode's ad stage skips. */
    @Provides
    @IntoSet
    fun printStage(pcm: PcmStore): PipelineStage = PrintStage(pcm)

    /** Publisher transcript → this download's timeline; finds the inserted ads the player skips (S2-03b). */
    @Provides
    @IntoSet
    fun syncStage(
        router: CapabilityRouter,
        pcm: PcmStore,
        source: PublisherTranscriptSource,
        tuning: TuningSettings,
    ): PipelineStage = SyncStage(router, pcm, source) { tuning.tuning().matching }

    /**
     * S2-04: the episode's own transcript, on the phone, when the publisher has none (ML Kit speech; the feed's
     * language picks the recognizer, which is downloaded on first use).
     */
    @Provides
    @IntoSet
    fun asrStage(
        router: CapabilityRouter,
        pcm: PcmStore,
        source: PublisherTranscriptSource,
        db: SemaPodDatabase,
        tuning: TuningSettings,
    ): PipelineStage = AdWiring.asr(router, pcm, source, db, tuning)

    /**
     * S3-01: host reads, from SYNC's words, with Gemini Nano when AICore has it, and (d) the reads remembered from
     * the show's 30 newest other episodes.
     */
    @Provides
    @IntoSet
    fun adStage(router: CapabilityRouter, db: SemaPodDatabase, tuning: TuningSettings): PipelineStage =
        AdWiring.ads(router, db) { tuning.tuning().adSearch }

    /**
     * Imports publisher chapters/transcript first (no-op when already done), then reads the stored segments.
     * Word times aren't persisted by S1-07, so the transcript counts as coarse and ALIGN refines it.
     */
    @Provides
    fun publisherTranscripts(db: SemaPodDatabase, importer: PublisherImporter): PublisherTranscriptSource =
        PublisherTranscriptSource { episodeId ->
            try {
                importer.ensureImported(episodeId)
            } catch (e: IOException) {
                Log.i("Analysis", "publisher import failed; continuing with what is stored", e)
            }
            val segments = db.publisherDao().segments(episodeId).map {
                SpeakerLabel.split(TranscriptSegment(it.startMs, it.endMs, it.text, it.speaker))
            }
            val episode = db.episodeDao().get(episodeId)
            val feedMs = episode?.durationS?.let { it * MS_PER_S }
            val language = db.episodeDao().transcripts(episodeId).firstNotNullOfOrNull { it.language }
                ?: episode?.let { db.podcastDao().get(it.podcastId)?.language }
            SourceInput(
                transcript = segments.takeIf { it.isNotEmpty() }?.let(PublisherTranscript::fromSegments),
                durationMs = db.playbackDao().state(episodeId)?.durationMs ?: feedMs,
                publisherDurationMs = feedMs,
                language = language,
            )
        }

    /**
     * Analysis decodes the downloaded file (S2-04), the same file playback uses offline; without one, the copy of a
     * stream complete in the cache, the same bytes that played (S5-27).
     */
    @Provides
    fun episodeAudio(
        files: EpisodeAudioFile,
        streams: StreamAudioCopies,
        forAnalysis: AnalysisDownloads,
    ): EpisodeAudio = object : EpisodeAudio {
        override suspend fun file(episodeId: Long): File? = files.file(episodeId) ?: streams.file(episodeId)

        override suspend fun released(episodeId: Long) = streams.release(episodeId)

        override suspend fun heard(episodeId: Long) = forAnalysis.heard(episodeId)

        override suspend fun unusable(episodeId: Long) = forAnalysis.unusable(episodeId)
    }

    private const val MS_PER_S = 1_000L
}

/** Builders shared by several of [AnalysisWiring]'s stages (one ad stage's early pass serves HEAD and ASR). */
private object AdWiring {
    /** About 2.4 million landmarks at most (≈ 19 MB while a scan runs); spots rotate, the newest matter. */
    private const val SPOT_EPISODES = 100
    private const val MEMORY_EPISODES = 30

    /** Matching cost grows with prints × sketch; a show's sponsors rotate, the newest reads matter. */
    private const val MAX_PRINTS = 120

    fun spotLibrary(db: SemaPodDatabase) = object : SpotLibrary {
        override suspend fun hasPrints(episodeId: Long) =
            db.adMemoryDao().stamps(episodeId, SpotPrints.ARTIFACT_KEY, StageId.PRINTS.key, 1).isNotEmpty()

        override suspend fun prints(episodeId: Long) =
            db.adMemoryDao().newest(episodeId, SpotPrints.ARTIFACT_KEY, StageId.PRINTS.key, SPOT_EPISODES)
                .flatMap(SpotPrints::decode)
    }

    fun asr(
        router: CapabilityRouter,
        pcm: PcmStore,
        source: PublisherTranscriptSource,
        db: SemaPodDatabase,
        tuning: TuningSettings,
    ): AsrStage {
        // S3-01h: the likely ad regions are recognised first and handed to an early ad pass.
        val ads = ads(router, db)
        return AsrStage(
            router = router,
            pcm = pcm,
            publisher = source,
            early = { ctx, words -> ads.early(ctx, words) },
            adQuality = { tuning.tuning().adBreaks },
            quality = tuning::quality, // S2-04i
        )
    }

    fun ads(router: CapabilityRouter, db: SemaPodDatabase, search: () -> AdSearch = { AdSearch.EVERYWHERE }) = AdStage(
        llm = LlmRunner(router, RoomLlmCache(db.llmCacheDao(), System::currentTimeMillis)),
        router = router,
        memory = AdMemory { id ->
            ShowAdMemory(
                db.adMemoryDao().ofShow(id, ReadPrints.ARTIFACT_KEY, MEMORY_EPISODES)
                    .flatMap(ReadPrints::decode)
                    .take(MAX_PRINTS),
                show = db.episodeDao().get(id)?.let { db.podcastDao().get(it.podcastId)?.title },
            )
        },
        search = search,
    )
}
