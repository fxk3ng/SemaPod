/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.library

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A new episode worth a notification (S1-17). */
data class NewEpisode(
    val episodeId: Long,
    val podcastId: Long,
    val title: String?,
    val podcastTitle: String?,
    val firstSeenMs: Long,
)

/** Per-podcast "notify me" and the episodes it applies to. */
@Dao
interface NewEpisodeDao {
    @Query("UPDATE podcast SET notifyNew = :enabled WHERE id = :podcastId")
    suspend fun setNotifyNew(podcastId: Long, enabled: Boolean)

    @Query("SELECT notifyNew FROM podcast WHERE id = :podcastId")
    fun observeNotifyNew(podcastId: Long): Flow<Boolean?>

    // The S3-02 "support the creator" switch lives here too: both are per-podcast switches on the podcast page.
    @Query("UPDATE podcast SET playHostReads = :enabled WHERE id = :podcastId")
    suspend fun setPlayHostReads(podcastId: Long, enabled: Boolean)

    @Query("SELECT playHostReads FROM podcast WHERE id = :podcastId")
    fun observePlayHostReads(podcastId: Long): Flow<Boolean?>

    /** The switch of the podcast an episode belongs to. */
    @Query("SELECT p.playHostReads FROM episode e JOIN podcast p ON p.id = e.podcastId WHERE e.id = :episodeId")
    fun observePlayHostReadsOfEpisode(episodeId: Long): Flow<Boolean?>

    // S3-06a "clean up speech", the third per-podcast switch on the podcast page.
    @Query("UPDATE podcast SET enhanceSpeech = :enabled WHERE id = :podcastId")
    suspend fun setEnhanceSpeech(podcastId: Long, enabled: Boolean)

    @Query("SELECT enhanceSpeech FROM podcast WHERE id = :podcastId")
    fun observeEnhanceSpeech(podcastId: Long): Flow<Boolean?>

    /** The switch of the podcast [episodeId] belongs to (the player's audio sheet sets it while listening). */
    @Query(
        "UPDATE podcast SET enhanceSpeech = :enabled WHERE id = (SELECT podcastId FROM episode WHERE id = :episodeId)",
    )
    suspend fun setEnhanceSpeechOfEpisode(episodeId: Long, enabled: Boolean)

    @Query("SELECT p.enhanceSpeech FROM episode e JOIN podcast p ON p.id = e.podcastId WHERE e.id = :episodeId")
    fun observeEnhanceSpeechOfEpisode(episodeId: Long): Flow<Boolean?>

    /** When the newest episode was first seen, across the library: the notifier's next watermark. */
    @Query("SELECT MAX(firstSeenMs) FROM episode")
    suspend fun latestFirstSeen(): Long?

    /**
     * Episodes first seen in (sinceMs, upToMs] in podcasts with notifications on, newest first. A first fetch adds
     * a podcast's whole back catalogue at once; the caller keeps that out with its watermark.
     */
    @Query(
        """
        SELECT e.id AS episodeId, e.podcastId, e.title, p.title AS podcastTitle, e.firstSeenMs
        FROM episode e JOIN podcast p ON p.id = e.podcastId
        WHERE p.notifyNew = 1 AND e.firstSeenMs > :sinceMs AND e.firstSeenMs <= :upToMs
        ORDER BY e.firstSeenMs DESC, e.pubDateMs DESC
        LIMIT :limit
        """,
    )
    suspend fun since(sinceMs: Long, upToMs: Long, limit: Int): List<NewEpisode>
}
