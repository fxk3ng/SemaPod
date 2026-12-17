/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.player.playback.LoudnessSource
import app.semapod.sema.core.acoustic.Acoustics
import app.semapod.sema.core.loudness.EpisodeLoudness
import app.semapod.sema.core.loudness.LoudnessStage
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.publisher.SpeakerLabel
import app.semapod.sema.data.SemaPodDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** S3-05: speaker loudness measured in the analysis, applied on playback. */
@Module
@InstallIn(SingletonComponent::class)
object LoudnessWiring {
    @Provides
    @IntoSet
    fun loudnessStage(pcm: PcmStore): PipelineStage = LoudnessStage(pcm)

    @Provides
    fun loudnessSource(db: SemaPodDatabase): LoudnessSource = LoudnessSource { episodeId ->
        combine(
            db.semDao().observeArtifact(episodeId, EpisodeLoudness.ARTIFACT_KEY).distinctUntilChanged()
                .map { it?.let(EpisodeLoudness::decode) },
            db.semDao().observeArtifact(episodeId, Acoustics.ARTIFACT_KEY).distinctUntilChanged()
                .map { Acoustics.decode(it) },
            db.semDao().observeSpeakers(episodeId).map { rows ->
                rows.associate {
                    it.speakerId to
                        SpeakerLabel.shown(it.speakerId, it.label)
                }
            }
                .distinctUntilChanged(),
            db.speakerSoundDao().observeForEpisode(episodeId).distinctUntilChanged(),
        ) { loudness, acoustics, names, sounds ->
            val speakers = loudness?.speakers?.keys.orEmpty()
            EpisodeSounds.of(loudness, acoustics, EpisodeSounds.profiles(episodeId, speakers, names, sounds))
        }.flowOn(Dispatchers.Default)
    }
}
