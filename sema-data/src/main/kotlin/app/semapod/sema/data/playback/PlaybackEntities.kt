/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.playback

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import app.semapod.sema.data.library.EpisodeEntity
import kotlinx.coroutines.flow.Flow

/** Per-episode listening state. Rows exist only for episodes that were played at least once. */
@Entity(
    tableName = "episode_state",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class EpisodeStateEntity(
    @PrimaryKey val episodeId: Long,
    val positionMs: Long,
    /** From the player once known; the feed's duration is often missing or wrong. */
    val durationMs: Long?,
    val completed: Boolean,
    val lastPlayedMs: Long,
)

@Entity(
    tableName = "bookmark",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("episodeId")],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val episodeId: Long,
    val positionMs: Long,
    val createdMs: Long,
    val label: String? = null,
)

/** The play queue, in [sortKey] order. The first row is the current episode. */
@Entity(
    tableName = "queue_item",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class QueueItemEntity(@PrimaryKey val episodeId: Long, val sortKey: Int)

/** Queue row joined with what the UI and the player need. */
data class QueuedEpisode(
    val episodeId: Long,
    val sortKey: Int,
    val title: String?,
    val podcastTitle: String?,
    val enclosureUrl: String?,
    val durationS: Long?,
    /** The episode's own artwork, else the show's (S1-21). */
    val imageUrl: String? = null,
)

/** Everything the player needs to build a media item for one episode. */
data class PlayableEpisode(
    val episodeId: Long,
    val title: String?,
    val podcastTitle: String?,
    val enclosureUrl: String?,
    val enclosureType: String?,
    val episodeImageUrl: String?,
    val podcastImageUrl: String?,
    val durationS: Long?,
)

@Suppress("TooManyFunctions") // listening state, bookmarks and queue share one DAO; each method is one query
@Dao
abstract class PlaybackDao {
    @Query(
        """
        SELECT e.id AS episodeId, e.title, p.title AS podcastTitle, e.enclosureUrl, e.enclosureType,
               e.imageUrl AS episodeImageUrl, p.imageUrl AS podcastImageUrl, e.durationS
        FROM episode e JOIN podcast p ON p.id = e.podcastId
        WHERE e.id IN (:episodeIds)
        """,
    )
    abstract suspend fun playable(episodeIds: List<Long>): List<PlayableEpisode>

    @Query("SELECT * FROM episode_state WHERE episodeId = :episodeId")
    abstract suspend fun state(episodeId: Long): EpisodeStateEntity?

    @Query("SELECT * FROM episode_state WHERE episodeId IN (SELECT id FROM episode WHERE podcastId = :podcastId)")
    abstract fun observeStatesForPodcast(podcastId: Long): Flow<List<EpisodeStateEntity>>

    @Upsert
    abstract suspend fun saveState(state: EpisodeStateEntity)

    @Insert
    abstract suspend fun addBookmark(bookmark: BookmarkEntity): Long

    @Query("DELETE FROM bookmark WHERE id = :id")
    abstract suspend fun deleteBookmark(id: Long)

    @Query("SELECT * FROM bookmark WHERE episodeId = :episodeId ORDER BY positionMs")
    abstract fun observeBookmarks(episodeId: Long): Flow<List<BookmarkEntity>>

    @Query(
        """
        SELECT q.episodeId, q.sortKey, e.title, p.title AS podcastTitle, e.enclosureUrl, e.durationS,
            COALESCE(e.imageUrl, p.imageUrl) AS imageUrl
        FROM queue_item q JOIN episode e ON e.id = q.episodeId JOIN podcast p ON p.id = e.podcastId
        ORDER BY q.sortKey
        """,
    )
    abstract fun observeQueue(): Flow<List<QueuedEpisode>>

    @Query("SELECT episodeId FROM queue_item ORDER BY sortKey")
    abstract suspend fun queueIds(): List<Long>

    @Query("DELETE FROM queue_item")
    protected abstract suspend fun clearQueue()

    @Insert
    protected abstract suspend fun insertQueue(items: List<QueueItemEntity>)

    /** Replaces the whole queue (the player's playlist is the source of truth while it runs). */
    @Transaction
    open suspend fun replaceQueue(episodeIds: List<Long>) {
        clearQueue()
        insertQueue(episodeIds.distinct().mapIndexed { i, id -> QueueItemEntity(id, i) })
    }
}
