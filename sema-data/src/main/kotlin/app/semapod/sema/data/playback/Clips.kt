/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.playback

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import app.semapod.sema.data.library.EpisodeEntity
import kotlinx.coroutines.flow.Flow

/**
 * A clip the listener kept (S4-05): where it lies in the episode and how it was cut, not the audio. It opens in the
 * editor again as it was left, and is made anew when shared.
 */
@Entity(
    tableName = "clip",
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], ["episodeId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("episodeId")],
)
data class ClipEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val episodeId: Long,
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val note: String = "",
    /** Without "#", separated by commas. */
    val tags: String = "",
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    /** With the player's sound (S4-02). */
    val processed: Boolean = false,
    val withoutAds: Boolean = false,
    val createdMs: Long = 0,
)

/** A kept clip with what its row shows. */
data class ClipRow(
    @Embedded val clip: ClipEntity,
    val episodeTitle: String?,
    val podcastTitle: String?,
    val imageUrl: String?,
    /** The episode's guid for links; null when the feed gave none. */
    val guid: String?,
    val link: String?,
    val audioUrl: String?,
    /** The player's where known, else the feed's. */
    val durationMs: Long?,
)

@Dao
interface ClipDao {
    /** Newest first. */
    @Query(
        """
        SELECT c.*, e.title AS episodeTitle, p.title AS podcastTitle, COALESCE(e.imageUrl, p.imageUrl) AS imageUrl,
               e.guid AS guid, e.link AS link, e.enclosureUrl AS audioUrl,
               COALESCE(s.durationMs, e.durationS * 1000) AS durationMs
        FROM clip c
        JOIN episode e ON e.id = c.episodeId
        JOIN podcast p ON p.id = e.podcastId
        LEFT JOIN episode_state s ON s.episodeId = c.episodeId
        ORDER BY c.createdMs DESC, c.id DESC
        """,
    )
    fun observeAll(): Flow<List<ClipRow>>

    @Query("SELECT * FROM clip WHERE id = :id")
    suspend fun get(id: Long): ClipEntity?

    /** The episode's length: the player's where known, else the feed's. */
    @Query(
        """
        SELECT COALESCE(s.durationMs, e.durationS * 1000) FROM episode e
        LEFT JOIN episode_state s ON s.episodeId = e.id WHERE e.id = :episodeId
        """,
    )
    suspend fun episodeDurationMs(episodeId: Long): Long?

    /** S4-05: a link's episode; when two podcasts use one guid, the newest. */
    @Query("SELECT id FROM episode WHERE guid = :guid OR stableId = :guid ORDER BY pubDateMs DESC LIMIT 1")
    suspend fun episodeByGuid(guid: String): Long?

    @Upsert
    suspend fun save(clip: ClipEntity): Long

    @Query("DELETE FROM clip WHERE id = :id")
    suspend fun delete(id: Long)
}
