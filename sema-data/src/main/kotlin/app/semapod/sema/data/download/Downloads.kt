/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.download

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import app.semapod.sema.data.library.EpisodeEntity
import kotlinx.coroutines.flow.Flow

/** Download lifecycle. REMOVED rows remember that a file was deleted so auto-download won't fetch it again. */
enum class DownloadState { QUEUED, RUNNING, DONE, FAILED, REMOVED }

@Entity(
    tableName = "download",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("state")],
)
data class DownloadEntity(
    @PrimaryKey val episodeId: Long,
    val state: DownloadState,
    /** Requested by an auto-download rule rather than by the user; only these are evicted for space first. */
    val auto: Boolean,
    /** File name inside the app's download directory, set once the download starts. */
    val fileName: String? = null,
    val bytesDone: Long = 0,
    val bytesTotal: Long? = null,
    /** Validators of the partial file, for `If-Range` on resume. */
    val etag: String? = null,
    val lastModified: String? = null,
    val error: String? = null,
    val requestedMs: Long,
    val completedMs: Long? = null,
    /** S5-55: fetched only for the analysis; the file goes as soon as it has been heard. */
    @ColumnInfo(defaultValue = "0")
    val analysisOnly: Boolean = false,
)

/** A finished download joined with what eviction and cleanup rules need. */
data class StoredDownload(
    val episodeId: Long,
    val podcastId: Long,
    val fileName: String,
    val bytes: Long,
    val auto: Boolean,
    val pubDateMs: Long?,
    val completedMs: Long?,
    val played: Boolean,
)

/** An episode that an auto-download rule may fetch. */
data class AutoDownloadCandidate(
    val episodeId: Long,
    val podcastId: Long,
    val pubDateMs: Long?,
    val played: Boolean,
    val downloadState: DownloadState?,
)

@Dao
@Suppress("TooManyFunctions") // one query per question the download module asks; splitting would scatter the table
interface DownloadDao {
    @Query("SELECT * FROM download WHERE episodeId = :episodeId")
    suspend fun get(episodeId: Long): DownloadEntity?

    @Query("SELECT * FROM download WHERE episodeId IN (SELECT id FROM episode WHERE podcastId = :podcastId)")
    fun observeForPodcast(podcastId: Long): Flow<List<DownloadEntity>>

    @Upsert
    suspend fun save(download: DownloadEntity)

    @Query(
        "UPDATE download SET bytesDone = :done, bytesTotal = :total WHERE episodeId = :episodeId AND state = 'RUNNING'",
    )
    suspend fun progress(episodeId: Long, done: Long, total: Long?)

    /** A running download was stopped from outside; back to the queue with what it needs to resume. */
    @Query(
        "UPDATE download SET state = 'QUEUED', bytesDone = :done, etag = :etag, lastModified = :lastModified " +
            "WHERE episodeId = :episodeId AND state = 'RUNNING'",
    )
    suspend fun requeue(episodeId: Long, done: Long, etag: String?, lastModified: String?)

    @Query("SELECT fileName FROM download WHERE episodeId = :episodeId AND state = 'DONE'")
    suspend fun doneFileName(episodeId: Long): String?

    /** S5-26: the downloaded file's length, or null while there is none. */
    @Query("SELECT bytesDone FROM download WHERE episodeId = :episodeId AND state = 'DONE'")
    fun observeDoneBytes(episodeId: Long): Flow<Long?>

    @Query(
        "SELECT fileName FROM download WHERE fileName IS NOT NULL AND state IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED')",
    )
    suspend fun liveFileNames(): List<String>

    @Query(
        """
        SELECT d.episodeId, e.podcastId, d.fileName, d.bytesDone AS bytes, d.auto, e.pubDateMs, d.completedMs,
               COALESCE(s.completed, 0) AS played
        FROM download d JOIN episode e ON e.id = d.episodeId LEFT JOIN episode_state s ON s.episodeId = d.episodeId
        WHERE d.state = 'DONE' AND d.fileName IS NOT NULL AND d.analysisOnly = 0
        """,
    )
    suspend fun stored(): List<StoredDownload>

    /** Downloaded episodes that have been played to the end (delete-after-played rule). */
    @Query(
        "SELECT d.episodeId FROM download d JOIN episode_state s ON s.episodeId = d.episodeId " +
            "WHERE d.state = 'DONE' AND s.completed = 1",
    )
    fun observePlayedDone(): Flow<List<Long>>

    /** Finished downloads, newest first (Android Auto's "Downloads" list, S1-08). */
    @Query("SELECT episodeId FROM download WHERE state = 'DONE' AND analysisOnly = 0 ORDER BY completedMs DESC")
    suspend fun doneEpisodeIds(): List<Long>

    @Query("SELECT COALESCE(SUM(bytesDone), 0) FROM download WHERE state = 'DONE'")
    fun observeStoredBytes(): Flow<Long>

    /** Episodes of auto-download podcasts, newest first per podcast, with their played and download state. */
    @Query(
        """
        SELECT e.id AS episodeId, e.podcastId, e.pubDateMs, COALESCE(s.completed, 0) AS played,
               d.state AS downloadState
        FROM episode e JOIN podcast p ON p.id = e.podcastId
        LEFT JOIN episode_state s ON s.episodeId = e.id LEFT JOIN download d ON d.episodeId = e.id
        WHERE p.autoDownload = 1 AND e.enclosureUrl IS NOT NULL
        ORDER BY e.podcastId, e.pubDateMs DESC, e.id DESC
        """,
    )
    suspend fun autoDownloadCandidates(): List<AutoDownloadCandidate>

    /** S5-55: the same for podcasts whose episodes are only analysed, without those the recognizer has heard. */
    @Query(
        """
        SELECT e.id AS episodeId, e.podcastId, e.pubDateMs, COALESCE(s.completed, 0) AS played,
               d.state AS downloadState
        FROM episode e JOIN podcast p ON p.id = e.podcastId
        LEFT JOIN episode_state s ON s.episodeId = e.id LEFT JOIN download d ON d.episodeId = e.id
        WHERE p.analyseOnly = 1 AND p.autoAnalyse = 1 AND e.enclosureUrl IS NOT NULL
        ORDER BY e.podcastId, e.pubDateMs DESC, e.id DESC
        """,
    )
    suspend fun analysisCandidates(): List<AutoDownloadCandidate>

    /** S5-55: episodes whose audio the analysis has heard: their transcript is there. */
    @Query("SELECT episodeId FROM sem_stage WHERE stage = 'asr'")
    suspend fun transcribed(): List<Long>

    /** S5-55: files here or on their way that only the analysis needs. */
    @Query("SELECT * FROM download WHERE analysisOnly = 1 AND state IN ('QUEUED', 'RUNNING', 'DONE')")
    suspend fun analysisOnly(): List<DownloadEntity>

    @Query("DELETE FROM download WHERE episodeId = :episodeId")
    suspend fun forget(episodeId: Long)
}
