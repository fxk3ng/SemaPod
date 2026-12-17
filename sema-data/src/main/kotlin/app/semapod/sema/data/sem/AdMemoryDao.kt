/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import androidx.room.Dao
import androidx.room.Query

/** S3-01 d: what earlier episodes of the same show stored about their ad reads. */
@Dao
interface AdMemoryDao {
    /** The artifact [key] of the show's other episodes, newest first. */
    @Query(
        """
        SELECT a.payload FROM sem_artifact a
        JOIN episode e ON e.id = a.episodeId
        WHERE a.`key` = :key AND a.episodeId != :episodeId
            AND e.podcastId = (SELECT podcastId FROM episode WHERE id = :episodeId)
        ORDER BY COALESCE(e.pubDateMs, 0) DESC
        LIMIT :limit
        """,
    )
    suspend fun ofShow(episodeId: Long, key: String, limit: Int): List<String>

    /**
     * S3-01g: episodes other than [episodeId], of any show, whose [stage] stored a non-empty artifact [key]; the
     * newest runs first. Cheap: for the stage's input hash.
     */
    @Query(
        """
        SELECT s.episodeId AS episodeId, s.completedAtMs AS completedAtMs FROM sem_stage s
        JOIN sem_artifact a ON a.episodeId = s.episodeId AND a.`key` = :key
        WHERE s.stage = :stage AND s.episodeId != :episodeId AND a.payload != '[]'
        ORDER BY s.completedAtMs DESC
        LIMIT :limit
        """,
    )
    suspend fun stamps(episodeId: Long, key: String, stage: String, limit: Int): List<ArtifactStamp>

    /** The payloads of [stamps], in the same order. */
    @Query(
        """
        SELECT a.payload FROM sem_artifact a
        JOIN sem_stage s ON s.episodeId = a.episodeId AND s.stage = :stage
        WHERE a.`key` = :key AND a.episodeId != :episodeId AND a.payload != '[]'
        ORDER BY s.completedAtMs DESC
        LIMIT :limit
        """,
    )
    suspend fun newest(episodeId: Long, key: String, stage: String, limit: Int): List<String>
}

/** Which episode stored an artifact, and when its stage ran. */
data class ArtifactStamp(val episodeId: Long, val completedAtMs: Long)
