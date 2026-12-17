/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.library

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A podcast's own playback settings (S5-08). */
data class PodcastPlaybackRow(val speed: Float?, val skipFirstS: Int, val skipLastS: Int)

@Dao
interface PodcastPlaybackDao {
    @Query("SELECT speed, skipFirstS, skipLastS FROM podcast WHERE id = :podcastId")
    fun observe(podcastId: Long): Flow<PodcastPlaybackRow?>

    /** The settings of the podcast [episodeId] belongs to: the player follows them episode by episode. */
    @Query(
        "SELECT p.speed, p.skipFirstS, p.skipLastS FROM episode e JOIN podcast p ON p.id = e.podcastId " +
            "WHERE e.id = :episodeId",
    )
    fun observeOfEpisode(episodeId: Long): Flow<PodcastPlaybackRow?>

    @Query("UPDATE podcast SET speed = :speed, skipFirstS = :skipFirstS, skipLastS = :skipLastS WHERE id = :podcastId")
    suspend fun set(podcastId: Long, speed: Float?, skipFirstS: Int, skipLastS: Int)

    /** The player's speed control, while an episode of a show with its own speed plays. */
    @Query("UPDATE podcast SET speed = :speed WHERE id = (SELECT podcastId FROM episode WHERE id = :episodeId)")
    suspend fun setSpeedOfEpisode(episodeId: Long, speed: Float)
}
