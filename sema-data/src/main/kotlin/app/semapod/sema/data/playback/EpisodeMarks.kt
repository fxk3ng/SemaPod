/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.playback

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.semapod.sema.data.library.EpisodeEntity

/** An episode the listener starred (S1-13). */
@Entity(
    tableName = "episode_favorite",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class FavoriteEntity(@PrimaryKey val episodeId: Long, val addedMs: Long)

/**
 * What the listener says about episodes: favorite, played, unplayed. Marking played without listening keeps
 * [EpisodeStateEntity.lastPlayedMs] (0 for a new row), so the episode doesn't show up in the history.
 */
@Dao
abstract class EpisodeMarksDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertFavorite(favorite: FavoriteEntity)

    @Query("DELETE FROM episode_favorite WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteFavorite(episodeId: Long)

    open suspend fun setFavorite(episodeId: Long, favorite: Boolean, nowMs: Long) {
        if (favorite) insertFavorite(FavoriteEntity(episodeId, nowMs)) else deleteFavorite(episodeId)
    }

    @Query("SELECT * FROM episode_state WHERE episodeId IN (:episodeIds)")
    protected abstract suspend fun states(episodeIds: List<Long>): List<EpisodeStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun saveStates(states: List<EpisodeStateEntity>)

    /** Played: finished, position back to 0. Unplayed: also position 0, so it starts from the beginning. */
    @Transaction
    open suspend fun setPlayed(episodeIds: List<Long>, played: Boolean) {
        episodeIds.chunked(CHUNK).forEach { chunk ->
            val known = states(chunk).associateBy { it.episodeId }
            saveStates(
                chunk.map { id ->
                    known[id]?.copy(positionMs = 0, completed = played)
                        ?: EpisodeStateEntity(
                            id,
                            positionMs = 0,
                            durationMs = null,
                            completed = played,
                            lastPlayedMs = 0,
                        )
                },
            )
        }
    }

    @Query("SELECT id FROM episode WHERE podcastId = :podcastId AND COALESCE(pubDateMs, 0) <= :atOrBeforeMs")
    abstract suspend fun episodesUpTo(podcastId: Long, atOrBeforeMs: Long): List<Long>

    private companion object {
        /** SQLite's bound-variable limit is 999 on older versions. */
        const val CHUNK = 500
    }
}
