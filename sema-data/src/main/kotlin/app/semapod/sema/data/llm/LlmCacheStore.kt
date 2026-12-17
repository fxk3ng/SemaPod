/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.llm

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.semapod.sema.core.llm.LlmCache

/**
 * LLM results, content-addressed (S2-06). Not tied to an episode: the same question gives the same answer
 * whichever episode asked, and rows outlive deleted episodes until [LlmCacheDao.prune] drops the least recently
 * used ones.
 */
@Entity(
    tableName = "llm_cache",
    primaryKeys = ["stage", "modelId", "inputHash"],
    indices = [Index("lastUsedMs")],
)
data class LlmCacheEntity(
    val stage: String,
    val modelId: String,
    val inputHash: String,
    val value: String,
    val lastUsedMs: Long,
)

@Dao
abstract class LlmCacheDao {
    @Query("SELECT value FROM llm_cache WHERE stage = :stage AND modelId = :modelId AND inputHash = :inputHash")
    abstract suspend fun value(stage: String, modelId: String, inputHash: String): String?

    @Query(
        "UPDATE llm_cache SET lastUsedMs = :nowMs " +
            "WHERE stage = :stage AND modelId = :modelId AND inputHash = :inputHash",
    )
    abstract suspend fun touch(stage: String, modelId: String, inputHash: String, nowMs: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun put(row: LlmCacheEntity)

    @Query("SELECT COUNT(*) FROM llm_cache")
    abstract suspend fun count(): Int

    /** Keeps the [keep] most recently used rows. */
    @Query(
        "DELETE FROM llm_cache WHERE rowid NOT IN (SELECT rowid FROM llm_cache ORDER BY lastUsedMs DESC LIMIT :keep)",
    )
    abstract suspend fun prune(keep: Int)

    @Transaction
    open suspend fun get(stage: String, modelId: String, inputHash: String, nowMs: Long): String? =
        value(stage, modelId, inputHash)?.also { touch(stage, modelId, inputHash, nowMs) }
}

class RoomLlmCache(
    private val dao: LlmCacheDao,
    private val nowMs: () -> Long,
    private val maxRows: Int = DEFAULT_MAX_ROWS,
    /** Pruning runs once the table is this far over [maxRows], not on every insert. */
    private val pruneSlack: Int = DEFAULT_PRUNE_SLACK,
) : LlmCache {
    override suspend fun get(stage: String, modelId: String, inputHash: String): String? =
        dao.get(stage, modelId, inputHash, nowMs())

    override suspend fun put(stage: String, modelId: String, inputHash: String, value: String) {
        dao.put(LlmCacheEntity(stage, modelId, inputHash, value, nowMs()))
        if (dao.count() > maxRows + pruneSlack) dao.prune(maxRows)
    }

    companion object {
        /** Answers are short (≤ ~1k tokens); 20k rows stay within a few MB. */
        const val DEFAULT_MAX_ROWS = 20_000
        const val DEFAULT_PRUNE_SLACK = 500
    }
}
