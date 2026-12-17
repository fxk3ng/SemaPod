/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis

import android.content.Context
import app.semapod.sema.analysis.audio.MediaCodecPcmStore
import app.semapod.sema.analysis.audio.StoredKnownAudio
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.SemChunkStore
import app.semapod.sema.data.sem.SemStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import java.io.File
import javax.inject.Singleton

/** The downloaded audio file of an episode, if any (bound by the app from the download module). */
fun interface EpisodeAudio {
    suspend fun file(episodeId: Long): File?

    /** The analysis is complete: a file made only for it may go (S5-27: the copy of a cached stream). */
    suspend fun released(episodeId: Long) = Unit

    /** The analysis gave up on this file (S5-58): it can't be read. */
    suspend fun unusable(episodeId: Long) = Unit

    /** Everything that listens to the audio is done (S5-55); the language model may still have to answer. */
    suspend fun heard(episodeId: Long) = Unit
}

/** Stages arrive as a multibound set (`@IntoSet` from each stage's module, S2-03 onwards); empty is valid. */
@Module
@InstallIn(SingletonComponent::class)
abstract class AnalysisModule {
    @Multibinds
    abstract fun stages(): Set<PipelineStage>

    companion object {
        /** Under the files directory: decoded audio while an analysis needs it. */
        const val PCM_DIRECTORY = "analysis-pcm"

        @Provides
        fun semStore(db: SemaPodDatabase): SemStore = SemStore(db.semDao())

        /** Decoded PCM is deleted once an episode's analysis is complete (≈ 115 MB per hour of audio). */
        @Provides
        fun job(
            stages: Set<@JvmSuppressWildcards PipelineStage>,
            db: SemaPodDatabase,
            pcm: PcmStore,
            audio: EpisodeAudio,
            times: AnalysisTimes,
        ): AnalysisJob = AnalysisJob(
            stages,
            SemStore(db.semDao()),
            SemChunkStore(db.semDao()),
            System::currentTimeMillis,
            times,
            onHeard = {
                audio.heard(it)
                // Deleted just now, or by the listener while the analysis went on with the decoded copy.
                if (audio.file(it) == null) pcm.release(it)
            },
        ) {
            pcm.release(it)
            audio.released(it)
        }

        /** S5-41: outside the backup, like everything else that says what was listened to. */
        @Provides
        @Singleton
        fun analysisTimes(@ApplicationContext context: Context) =
            AnalysisTimes(File(context.noBackupFilesDir, "analysis-times.jsonl"))

        @Provides
        @Singleton
        fun pcmStore(@ApplicationContext context: Context, db: SemaPodDatabase, audio: EpisodeAudio): PcmStore =
            MediaCodecPcmStore(File(context.filesDir, PCM_DIRECTORY), StoredKnownAudio(db.semDao())) {
                audio.file(it)
            }
    }
}
