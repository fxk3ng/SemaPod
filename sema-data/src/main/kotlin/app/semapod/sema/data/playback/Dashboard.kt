/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.playback

import androidx.room.Dao
import androidx.room.Query
import app.semapod.sema.data.people.NamedTalk
import kotlinx.coroutines.flow.Flow

/** S4-08: an episode not finished yet that has chapters. */
data class UnfinishedRow(
    val episodeId: Long,
    val title: String?,
    val podcastTitle: String?,
    val imageUrl: String?,
    val positionMs: Long,
    val durationMs: Long?,
)

data class EpisodeShow(val episodeId: Long, val title: String?, val podcastTitle: String?)

/** Someone with a page of their own in an episode. */
data class PersonPlace(val episodeId: Long, val nameKey: String)

data class SavedTotals(val heardMs: Long, val speedMs: Long, val silenceMs: Long, val adMs: Long)

/** What the dashboard reads besides [ListeningDao]; each query is one card's. */
@Dao
interface DashboardDao {
    /** The queue first, then what was begun (latest first), then the newest. */
    @Query(
        """
        SELECT e.id AS episodeId, e.title, p.title AS podcastTitle, COALESCE(e.imageUrl, p.imageUrl) AS imageUrl,
               COALESCE(s.positionMs, 0) AS positionMs, COALESCE(s.durationMs, e.durationS * 1000) AS durationMs
        FROM episode e
        JOIN podcast p ON p.id = e.podcastId
        LEFT JOIN episode_state s ON s.episodeId = e.id
        LEFT JOIN queue_item q ON q.episodeId = e.id
        WHERE COALESCE(s.completed, 0) = 0 AND (
            EXISTS (SELECT 1 FROM sem_chapter c WHERE c.episodeId = e.id)
            OR EXISTS (SELECT 1 FROM publisher_chapter c WHERE c.episodeId = e.id)
        )
        ORDER BY q.sortKey IS NULL, q.sortKey, COALESCE(s.positionMs, 0) = 0, s.lastPlayedMs DESC, e.pubDateMs DESC
        LIMIT :limit
        """,
    )
    fun observeUnfinished(limit: Int): Flow<List<UnfinishedRow>>

    /** Named speakers of the episodes the listener played. */
    @Query(
        """
        SELECT episodeId, label, talkTimeMs AS talkMs FROM sem_speaker
        WHERE label IS NOT NULL AND talkTimeMs > 0 AND (
            episodeId IN (SELECT episodeId FROM listening)
            OR episodeId IN (SELECT episodeId FROM episode_state WHERE lastPlayedMs > 0)
        )
        """,
    )
    fun observeHeardSpeakers(): Flow<List<NamedTalk>>

    @Query("SELECT episodeId, nameKey FROM episode_person ORDER BY episodeId DESC")
    fun observePeople(): Flow<List<PersonPlace>>

    @Query(
        """
        SELECT COALESCE(SUM(heardMs), 0) AS heardMs, COALESCE(SUM(speedMs), 0) AS speedMs,
               COALESCE(SUM(silenceMs), 0) AS silenceMs, COALESCE(SUM(adMs), 0) AS adMs
        FROM listening
        """,
    )
    fun observeTotals(): Flow<SavedTotals>

    /** Changes when there is something new to map: embeddings, chapters or ads came or went. */
    @Query(
        """
        SELECT (SELECT COUNT(*) || '/' || COALESCE(MAX(rowId), 0) FROM sem_embedding) || '/' ||
               (SELECT COUNT(*) || '/' || COALESCE(SUM(LENGTH(title)), 0) FROM sem_chapter) || '/' ||
               (SELECT COUNT(*) FROM sem_ad)
        """,
    )
    fun observeMapState(): Flow<String>

    /** The model most embeddings are from: vectors of different models can't be compared. */
    @Query("SELECT modelId FROM sem_embedding WHERE kind = 'CHUNK' GROUP BY modelId ORDER BY COUNT(*) DESC LIMIT 1")
    suspend fun embeddingModel(): String?

    /** The newest episodes with embeddings from [modelId]. */
    @Query(
        """
        SELECT e.id FROM episode e
        WHERE EXISTS (SELECT 1 FROM sem_embedding s WHERE s.episodeId = e.id AND s.modelId = :modelId)
        ORDER BY e.pubDateMs DESC LIMIT :limit
        """,
    )
    suspend fun mapped(modelId: String, limit: Int): List<Long>

    @Query("SELECT * FROM episode_state WHERE lastPlayedMs > 0 ORDER BY lastPlayedMs DESC LIMIT 1")
    fun observeLastPlayed(): Flow<EpisodeStateEntity?>

    @Query("SELECT episodeId FROM episode_state WHERE completed = 1 AND episodeId IN (:ids)")
    suspend fun finished(ids: List<Long>): List<Long>

    /** What is said in a stretch: the analysis' words, else the publisher's. */
    @Query(
        """
        SELECT text FROM (
            SELECT startMs, text FROM sem_utterance
            WHERE episodeId = :episodeId AND endMs > :startMs AND startMs < :endMs
            UNION ALL
            SELECT startMs, text FROM publisher_transcript_segment
            WHERE episodeId = :episodeId AND endMs > :startMs AND startMs < :endMs
                  AND NOT EXISTS (SELECT 1 FROM sem_utterance u WHERE u.episodeId = :episodeId)
        ) ORDER BY startMs
        """,
    )
    suspend fun spoken(episodeId: Long, startMs: Long, endMs: Long): List<String>

    @Query(
        "SELECT e.id AS episodeId, e.title, p.title AS podcastTitle FROM episode e " +
            "JOIN podcast p ON p.id = e.podcastId WHERE e.id IN (:ids)",
    )
    suspend fun shows(ids: List<Long>): List<EpisodeShow>
}
