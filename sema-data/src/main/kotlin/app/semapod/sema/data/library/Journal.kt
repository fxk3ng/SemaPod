/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.library

import androidx.room.Dao
import androidx.room.Query
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** One story in the Journal (S1-22): a new episode with its show and whatever can be said about it. */
data class JournalRow(
    val episodeId: Long,
    val podcastId: Long,
    val title: String?,
    val pubDateMs: Long,
    val durationS: Long?,
    val imageUrl: String?,
    /** The feed's description: `itunes:summary` / `description`, then `content:encoded`. */
    val summary: String?,
    val contentHtml: String?,
    val podcastTitle: String?,
    val podcastImageUrl: String?,
    val categories: String?,
    /** The analysis' summary (S2-08) once the episode was analysed. */
    val aiSummary: String?,
    val aiTldr: String?,
    val completed: Boolean?,
    val positionMs: Long?,
)

@Dao
interface JournalDao {
    /** Episodes released since [sinceMs], newest first, from shows that still have a feed. */
    @Query(
        """
        SELECT e.id AS episodeId, e.podcastId, e.title, e.pubDateMs, e.durationS, e.imageUrl, e.summary,
               e.contentHtml, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl, p.categories,
               s.summary AS aiSummary, s.tldr AS aiTldr, st.completed, st.positionMs
        FROM episode e
        JOIN podcast p ON p.id = e.podcastId
        LEFT JOIN sem_summary s ON s.episodeId = e.id
        LEFT JOIN episode_state st ON st.episodeId = e.id
        WHERE e.pubDateMs >= :sinceMs AND p.gone = 0
        ORDER BY e.pubDateMs DESC
        LIMIT :limit
        """,
    )
    fun observeSince(sinceMs: Long, limit: Int): Flow<List<JournalRow>>

    /** S5-22: how many there are in all; the list stops at its limit, the masthead's count doesn't. */
    @Query(
        "SELECT COUNT(*) FROM episode e JOIN podcast p ON p.id = e.podcastId " +
            "WHERE e.pubDateMs >= :sinceMs AND p.gone = 0",
    )
    fun observeCountSince(sinceMs: Long): Flow<Int>
}

/**
 * Feeds that haven't changed answer "not modified" and would never fill a new column: the categories (DB 17, S1-22),
 * support links (26, S5-56), more Podcasting 2.0 tags (27, S5-57). Forgetting the validators makes the next refresh
 * read every feed once in full.
 */
class RefetchFeeds : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE podcast SET etag = NULL, lastModified = NULL, bodyHash = NULL")
    }
}
