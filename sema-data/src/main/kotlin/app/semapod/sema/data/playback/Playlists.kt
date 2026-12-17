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
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.semapod.sema.data.library.EpisodeEntity
import kotlinx.coroutines.flow.Flow

// S5-16: named playlists beside the one play queue. Episodes go in without playing; a playlist is played by
// putting it in front of the queue. The listener's own lists: they live in the one database and its backup.

@Entity(tableName = "playlist")
data class PlaylistEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val createdMs: Long)

/** One episode in one playlist, in [sortKey] order; an episode is in a playlist at most once. */
@Entity(
    tableName = "playlist_item",
    primaryKeys = ["playlistId", "episodeId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("episodeId")],
)
data class PlaylistItemEntity(val playlistId: Long, val episodeId: Long, val sortKey: Int, val addedMs: Long)

/** A playlist as the overview shows it. */
data class PlaylistSummary(
    val id: Long,
    val name: String,
    val count: Int,
    /** Sum of the feeds' durations (the player's where known); 0 when none is known. */
    val totalS: Long,
    /** The first episode's artwork, else its show's. */
    val imageUrl: String?,
)

@Suppress("TooManyFunctions") // each method is one query or one small transaction, as in PlaybackDao
@Dao
abstract class PlaylistDao {
    @Query(
        """
        SELECT l.id, l.name, COUNT(i.episodeId) AS count,
               COALESCE(SUM(COALESCE(s.durationMs / 1000, e.durationS)), 0) AS totalS,
               (SELECT COALESCE(e2.imageUrl, p2.imageUrl) FROM playlist_item i2
                    JOIN episode e2 ON e2.id = i2.episodeId JOIN podcast p2 ON p2.id = e2.podcastId
                    WHERE i2.playlistId = l.id ORDER BY i2.sortKey LIMIT 1) AS imageUrl
        FROM playlist l
        LEFT JOIN playlist_item i ON i.playlistId = l.id
        LEFT JOIN episode e ON e.id = i.episodeId
        LEFT JOIN episode_state s ON s.episodeId = i.episodeId
        GROUP BY l.id
        ORDER BY l.name COLLATE NOCASE, l.id
        """,
    )
    abstract fun observePlaylists(): Flow<List<PlaylistSummary>>

    @Query("SELECT * FROM playlist WHERE id = :id")
    abstract fun observePlaylist(id: Long): Flow<PlaylistEntity?>

    @Insert
    protected abstract suspend fun insert(playlist: PlaylistEntity): Long

    suspend fun create(name: String, nowMs: Long): Long = insert(PlaylistEntity(name = name, createdMs = nowMs))

    @Query("UPDATE playlist SET name = :name WHERE id = :id")
    abstract suspend fun rename(id: Long, name: String)

    /** The playlist goes; its episodes stay in the library. */
    @Query("DELETE FROM playlist WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("SELECT episodeId FROM playlist_item WHERE playlistId = :playlistId ORDER BY sortKey")
    abstract suspend fun episodeIds(playlistId: Long): List<Long>

    /** The playlists [episodeId] is in, for the chooser's ticks. */
    @Query("SELECT playlistId FROM playlist_item WHERE episodeId = :episodeId")
    abstract fun observeMembership(episodeId: Long): Flow<List<Long>>

    @Query("SELECT COALESCE(MAX(sortKey) + 1, 0) FROM playlist_item WHERE playlistId = :playlistId")
    protected abstract suspend fun nextKey(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertItem(item: PlaylistItemEntity)

    /** Appends [episodeId] to the end, unless it's in the playlist already. */
    @Transaction
    open suspend fun add(playlistId: Long, episodeId: Long, nowMs: Long) {
        insertItem(PlaylistItemEntity(playlistId, episodeId, nextKey(playlistId), nowMs))
    }

    @Query("DELETE FROM playlist_item WHERE playlistId = :playlistId AND episodeId = :episodeId")
    abstract suspend fun remove(playlistId: Long, episodeId: Long)

    @Query("UPDATE playlist_item SET sortKey = :sortKey WHERE playlistId = :playlistId AND episodeId = :episodeId")
    protected abstract suspend fun setKey(playlistId: Long, episodeId: Long, sortKey: Int)

    /** Stores the order [episodeIds] (all of the playlist's, as the screen shows them after a move). */
    @Transaction
    open suspend fun reorder(playlistId: Long, episodeIds: List<Long>) {
        episodeIds.forEachIndexed { i, id -> setKey(playlistId, id, i) }
    }
}
