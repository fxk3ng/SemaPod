/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.library

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PodcastDao {
    @Query(
        """
        SELECT p.id, p.feedUrl, p.title, p.author, p.imageUrl, p.lastSuccessMs, p.lastError, p.gone,
               COUNT(e.id) AS episodeCount, MAX(e.pubDateMs) AS newestEpisodeMs, p.categories
        FROM podcast p LEFT JOIN episode e ON e.podcastId = p.id
        GROUP BY p.id
        ORDER BY COALESCE(p.title, p.feedUrl) COLLATE NOCASE
        """,
    )
    fun observeSubscriptions(): Flow<List<PodcastWithCount>>

    @Query("SELECT * FROM podcast WHERE id = :id")
    suspend fun get(id: Long): PodcastEntity?

    @Query("SELECT * FROM podcast WHERE feedUrl = :feedUrl")
    suspend fun byFeedUrl(feedUrl: String): PodcastEntity?

    @Query("SELECT * FROM podcast ORDER BY COALESCE(title, feedUrl) COLLATE NOCASE")
    suspend fun all(): List<PodcastEntity>

    @Query("SELECT id FROM podcast WHERE gone = 0 ORDER BY lastSuccessMs IS NOT NULL, lastSuccessMs")
    suspend fun refreshableIds(): List<Long>

    /** -1 when a podcast with the same feed URL exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(podcast: PodcastEntity): Long

    @Update
    suspend fun update(podcast: PodcastEntity)

    /** On ends `analyseOnly` (S5-55): the files stay. */
    @Query("UPDATE podcast SET autoDownload = :enabled, analyseOnly = analyseOnly AND NOT :enabled WHERE id = :id")
    suspend fun setAutoDownload(id: Long, enabled: Boolean)

    @Query("SELECT autoDownload FROM podcast WHERE id = :id")
    fun observeAutoDownload(id: Long): Flow<Boolean?>

    @Query("DELETE FROM podcast WHERE id = :id")
    suspend fun delete(id: Long)
}

/** Episode row identity, enough to upsert by (podcastId, stableId) without loading show notes. */
data class EpisodeKey(val stableId: String, val id: Long, val firstSeenMs: Long)

/** One feed item as the repository hands it over; [episode]'s id, podcastId and firstSeenMs are ignored. */
data class IncomingEpisode(val episode: EpisodeEntity, val transcripts: List<EpisodeTranscriptEntity>)

data class SyncCounts(val added: Int, val updated: Int)

@Dao
abstract class EpisodeDao {
    @Query("SELECT * FROM episode WHERE podcastId = :podcastId ORDER BY pubDateMs DESC, id DESC")
    abstract fun observeForPodcast(podcastId: Long): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episode WHERE podcastId = :podcastId ORDER BY pubDateMs DESC, id DESC")
    abstract suspend fun forPodcast(podcastId: Long): List<EpisodeEntity>

    @Query("SELECT * FROM episode WHERE id = :id")
    abstract suspend fun get(id: Long): EpisodeEntity?

    /** Titles for search results and other lists that show episodes from many podcasts. */
    @Query(
        "SELECT e.id AS episodeId, e.title AS episodeTitle, p.title AS podcastTitle " +
            "FROM episode e JOIN podcast p ON p.id = e.podcastId WHERE e.id IN (:ids)",
    )
    abstract suspend fun headers(ids: List<Long>): List<EpisodeHeader>

    @Query("SELECT * FROM episode_transcript WHERE episodeId = :episodeId")
    abstract suspend fun transcripts(episodeId: Long): List<EpisodeTranscriptEntity>

    @Query("SELECT stableId, id, firstSeenMs FROM episode WHERE podcastId = :podcastId")
    protected abstract suspend fun keys(podcastId: Long): List<EpisodeKey>

    @Insert
    protected abstract suspend fun insertAll(episodes: List<EpisodeEntity>): List<Long>

    @Update
    protected abstract suspend fun updateAll(episodes: List<EpisodeEntity>)

    @Query("DELETE FROM episode_transcript WHERE episodeId IN (SELECT id FROM episode WHERE podcastId = :podcastId)")
    protected abstract suspend fun deleteTranscripts(podcastId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertTranscripts(transcripts: List<EpisodeTranscriptEntity>)

    /**
     * Upserts a refreshed feed's items by (podcastId, stableId), in one transaction. Existing rows keep their id and
     * firstSeenMs, so downloads and play state attached to the id survive. Items missing from the feed are kept:
     * many feeds only list the newest N episodes. Duplicate stableIds within one feed: the first item wins.
     */
    @Transaction
    open suspend fun sync(podcastId: Long, incoming: List<IncomingEpisode>, nowMs: Long): SyncCounts {
        val existing = keys(podcastId).associateBy { it.stableId }
        val unique = incoming.distinctBy { it.episode.stableId }
        val (known, fresh) = unique.partition { it.episode.stableId in existing }
        updateAll(
            known.map {
                val key = existing.getValue(it.episode.stableId)
                it.episode.copy(id = key.id, podcastId = podcastId, firstSeenMs = key.firstSeenMs)
            },
        )
        val newIds = insertAll(fresh.map { it.episode.copy(id = 0, podcastId = podcastId, firstSeenMs = nowMs) })
        val idByStableId = existing.mapValues { it.value.id } + fresh.map { it.episode.stableId }.zip(newIds)
        deleteTranscripts(podcastId)
        insertTranscripts(
            unique.flatMap { item ->
                val id = idByStableId.getValue(item.episode.stableId)
                item.transcripts.map { it.copy(episodeId = id) }
            },
        )
        return SyncCounts(added = fresh.size, updated = known.size)
    }
}

/** Read-only lists across all podcasts, for search. */
@Dao
interface TitleDao {
    /** Every episode's title, for title search ([EpisodeTitleRow]); re-emits when a feed refresh changes episodes. */
    @Query(
        """
        SELECT e.id AS episodeId, e.podcastId, e.title, p.title AS podcastTitle, e.pubDateMs,
               COALESCE(e.imageUrl, p.imageUrl) AS imageUrl
        FROM episode e JOIN podcast p ON p.id = e.podcastId
        WHERE e.title IS NOT NULL
        """,
    )
    fun observeTitles(): Flow<List<EpisodeTitleRow>>

    /** S5-53: the titles of the show's other episodes, newest first. */
    @Query(
        "SELECT title FROM episode WHERE podcastId = :podcastId AND id != :except AND title IS NOT NULL " +
            "ORDER BY pubDateMs DESC, id DESC LIMIT :limit",
    )
    suspend fun titles(podcastId: Long, except: Long, limit: Int): List<String>
}

data class EpisodeTitleRow(
    val episodeId: Long,
    val podcastId: Long,
    val title: String,
    val podcastTitle: String?,
    val pubDateMs: Long?,
    val imageUrl: String?,
)

data class EpisodeHeader(val episodeId: Long, val episodeTitle: String, val podcastTitle: String)
