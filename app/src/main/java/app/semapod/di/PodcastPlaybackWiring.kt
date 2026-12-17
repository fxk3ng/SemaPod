/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.player.playback.PodcastPlayback
import app.semapod.player.playback.PodcastPlaybackSource
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.PodcastPlaybackRow
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** S5-08: the player reads a podcast's own speed and skips from the library. */
@Module
@InstallIn(SingletonComponent::class)
object PodcastPlaybackWiring {
    @Provides
    fun podcastPlaybackSource(db: SemaPodDatabase): PodcastPlaybackSource = object : PodcastPlaybackSource {
        override fun observe(episodeId: Long): Flow<PodcastPlayback> =
            db.podcastPlaybackDao().observeOfEpisode(episodeId).map { it.toPlayback() }

        override suspend fun saveSpeed(episodeId: Long, speed: Float) =
            db.podcastPlaybackDao().setSpeedOfEpisode(episodeId, speed)
    }
}

/** Seconds in the table, milliseconds in the player; no row (an episode not in the library) is no settings. */
fun PodcastPlaybackRow?.toPlayback(): PodcastPlayback = PodcastPlayback(
    speed = this?.speed,
    skipFirstMs = (this?.skipFirstS ?: 0) * MS_PER_S,
    skipLastMs = (this?.skipLastS ?: 0) * MS_PER_S,
)

private const val MS_PER_S = 1_000L
