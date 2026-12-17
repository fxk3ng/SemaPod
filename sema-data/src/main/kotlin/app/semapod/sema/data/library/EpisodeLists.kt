/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.library

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import app.semapod.sema.data.download.DownloadState
import kotlinx.coroutines.flow.Flow

/** One episode as lists show it: with its podcast, progress, download and favorite state (S1-13). */
data class EpisodeListRow(
    @Embedded val episode: EpisodeEntity,
    val podcastTitle: String?,
    val podcastImageUrl: String?,
    val positionMs: Long?,
    /** The player's duration once known (episode_state), else null. */
    val stateDurationMs: Long?,
    val completed: Boolean?,
    val lastPlayedMs: Long?,
    val downloadState: DownloadState?,
    val bytesDone: Long?,
    val bytesTotal: Long?,
    val favorite: Boolean,
) {
    val played: Boolean get() = completed == true
    val inProgress: Boolean get() = completed != true && (positionMs ?: 0) > 0

    /** Best known length: the player's, else the feed's. */
    val durationMs: Long? get() = stateDurationMs ?: episode.durationS?.let { it * MS_PER_S }

    /** 0..1 listened; null when nothing is known. */
    val progress: Float? get() {
        val total = durationMs?.takeIf { it > 0 } ?: return null
        return if (played) 1f else positionMs?.let { (it.toFloat() / total).coerceIn(0f, 1f) }
    }

    private companion object {
        const val MS_PER_S = 1_000L
    }
}

/** A file that is here only for the analysis (S5-55) isn't a download to the listener. */
private const val SELECT = """
    SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl,
           s.positionMs AS positionMs, s.durationMs AS stateDurationMs, s.completed AS completed,
           s.lastPlayedMs AS lastPlayedMs,
           CASE WHEN d.analysisOnly = 0 THEN d.state END AS downloadState, d.bytesDone AS bytesDone, d.bytesTotal AS bytesTotal,
           (f.episodeId IS NOT NULL) AS favorite
    FROM episode e
    JOIN podcast p ON p.id = e.podcastId
    LEFT JOIN episode_state s ON s.episodeId = e.id
    LEFT JOIN download d ON d.episodeId = e.id
    LEFT JOIN episode_favorite f ON f.episodeId = e.id
"""

/** Episode lists across the library: newest, in progress, downloaded, favorites, history, one podcast. */
@Dao
interface EpisodeListDao {
    @Query("$SELECT ORDER BY e.pubDateMs IS NULL, e.pubDateMs DESC, e.id DESC LIMIT :limit")
    fun observeNewest(limit: Int): Flow<List<EpisodeListRow>>

    @Query("$SELECT WHERE s.completed = 0 AND s.positionMs > 0 ORDER BY s.lastPlayedMs DESC")
    fun observeInProgress(): Flow<List<EpisodeListRow>>

    @Query("$SELECT WHERE d.state = 'DONE' AND d.analysisOnly = 0 ORDER BY d.completedMs DESC")
    fun observeDownloaded(): Flow<List<EpisodeListRow>>

    @Query("$SELECT WHERE f.episodeId IS NOT NULL ORDER BY f.addedMs DESC")
    fun observeFavorites(): Flow<List<EpisodeListRow>>

    /** Listened to (not merely marked played), most recent first. */
    @Query("$SELECT WHERE s.lastPlayedMs > 0 ORDER BY s.lastPlayedMs DESC LIMIT :limit")
    fun observeHistory(limit: Int): Flow<List<EpisodeListRow>>

    @Query("$SELECT WHERE e.podcastId = :podcastId ORDER BY e.pubDateMs IS NULL, e.pubDateMs DESC, e.id DESC")
    fun observePodcast(podcastId: Long): Flow<List<EpisodeListRow>>

    /** S5-23: episodes the analysis has worked on, most recently analysed first. */
    @Query(
        "$SELECT WHERE EXISTS (SELECT 1 FROM sem_stage st WHERE st.episodeId = e.id) " +
            "ORDER BY (SELECT MAX(st.completedAtMs) FROM sem_stage st WHERE st.episodeId = e.id) DESC LIMIT :limit",
    )
    fun observeAnalysed(limit: Int): Flow<List<EpisodeListRow>>

    /** S5-16: a playlist's episodes in its order. */
    @Query("$SELECT JOIN playlist_item i ON i.episodeId = e.id WHERE i.playlistId = :playlistId ORDER BY i.sortKey")
    fun observePlaylist(playlistId: Long): Flow<List<EpisodeListRow>>

    @Query("$SELECT WHERE e.id = :episodeId")
    fun observeEpisode(episodeId: Long): Flow<EpisodeListRow?>
}

/** The first and last release in the library; null when no episode has a date. */
data class ReleaseSpan(val firstMs: Long?, val lastMs: Long?)

/** S5-38: releases by day, for the calendar. The index on podcast and date answers all of it but the rows shown. */
@Dao
interface ReleaseDao {
    /** When something was released, from [fromMs] until before [untilMs]. */
    @Query("SELECT pubDateMs FROM episode WHERE pubDateMs >= :fromMs AND pubDateMs < :untilMs")
    fun observeTimes(fromMs: Long, untilMs: Long): Flow<List<Long>>

    @Query("$SELECT WHERE e.pubDateMs >= :fromMs AND e.pubDateMs < :untilMs ORDER BY e.pubDateMs DESC, e.id DESC")
    fun observeReleased(fromMs: Long, untilMs: Long): Flow<List<EpisodeListRow>>

    @Query("SELECT MIN(pubDateMs) AS firstMs, MAX(pubDateMs) AS lastMs FROM episode WHERE pubDateMs > 0")
    fun observeSpan(): Flow<ReleaseSpan>
}
