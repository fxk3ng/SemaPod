/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One episode on the analysis page (S1-19): what each stage recorded ([stages]: "stage<TAB>modelId" lines from
 * `sem_stage`) and how many ads it found.
 */
data class AnalysisRow(
    val episodeId: Long,
    val title: String?,
    val podcastTitle: String?,
    val imageUrl: String?,
    val downloaded: Boolean,
    val stages: String?,
    val lastAnalysedMs: Long?,
    val insertedAds: Int,
    val adReads: Int,
) {
    /** Stage key → the model id (or "skip:<why>", "cues:<why>") it recorded. */
    val stageModels: Map<String, String>
        get() = stages.orEmpty().lineSequence().mapNotNull { line ->
            line.split('\t', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }.toMap()
}

@Dao
interface AnalysisOverviewDao {
    /** Downloaded or analysed episodes, most recently analysed first, then newest downloads. */
    @Query(
        """
        SELECT e.id AS episodeId, e.title, p.title AS podcastTitle, COALESCE(e.imageUrl, p.imageUrl) AS imageUrl,
            (d.state = 'DONE') AS downloaded,
            (SELECT GROUP_CONCAT(s.stage || char(9) || s.modelId, char(10)) FROM sem_stage s
                WHERE s.episodeId = e.id) AS stages,
            (SELECT MAX(s.completedAtMs) FROM sem_stage s WHERE s.episodeId = e.id) AS lastAnalysedMs,
            (SELECT COUNT(*) FROM sem_ad a WHERE a.episodeId = e.id AND a.type = 'DAI') AS insertedAds,
            (SELECT COUNT(*) FROM sem_ad a WHERE a.episodeId = e.id AND a.type != 'DAI') AS adReads
        FROM episode e
        JOIN podcast p ON p.id = e.podcastId
        LEFT JOIN download d ON d.episodeId = e.id
        WHERE d.state = 'DONE' OR EXISTS (SELECT 1 FROM sem_stage s WHERE s.episodeId = e.id)
        ORDER BY lastAnalysedMs IS NULL, lastAnalysedMs DESC, d.completedMs DESC
        """,
    )
    fun observe(): Flow<List<AnalysisRow>>

    /**
     * S5-23: what the SEM holds per analysed episode, for the badge in every episode list. Its own query, so the
     * lists don't reload while an analysis writes.
     */
    @Query(
        """
        SELECT s.episodeId AS episodeId, COUNT(*) AS stages, MAX(s.completedAtMs) AS lastMs,
            (SELECT COUNT(*) FROM sem_ad a WHERE a.episodeId = s.episodeId) AS ads,
            (SELECT COUNT(*) FROM sem_chapter c WHERE c.episodeId = s.episodeId AND c.source = 'AI') AS chapters
        FROM sem_stage s
        GROUP BY s.episodeId
        """,
    )
    fun observeAnalysed(): Flow<List<AnalysedEpisode>>

    /**
     * S5-62: episodes analysed while the phone had no recognizer for them (no microphone permission yet, or no
     * language pack): their transcript is still to do.
     */
    @Query(
        """
        SELECT DISTINCT episodeId FROM sem_stage
        WHERE stage IN ('asr', 'sync') AND modelId = 'skip:no recognizer'
        """,
    )
    suspend fun withoutRecognizer(): List<Long>

    /** S4-10: the languages of the library's shows, as their feeds write them, the most common first. */
    @Query("SELECT language FROM podcast WHERE language IS NOT NULL GROUP BY language ORDER BY COUNT(*) DESC")
    suspend fun languages(): List<String>
}

/** S5-23: an episode the pipeline has worked on: [stages] recorded, [ads] found, [chapters] the AI made. */
data class AnalysedEpisode(val episodeId: Long, val stages: Int, val lastMs: Long?, val ads: Int, val chapters: Int)
