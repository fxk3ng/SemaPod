/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.playback

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.Upsert
import app.semapod.sema.core.listening.Stretch
import kotlinx.coroutines.flow.Flow

/**
 * S4-08: one [Stretch] of listening. It never leaves the device. Without a foreign key on purpose: unsubscribing
 * from a show doesn't take back the time spent with it. Episode ids are never reused.
 */
@Entity(tableName = "listening", primaryKeys = ["startMs", "episodeId"], indices = [Index("episodeId")])
data class ListeningEntity(
    val episodeId: Long,
    val startMs: Long,
    val endMs: Long,
    val heardMs: Long,
    val speedMs: Long,
    val silenceMs: Long,
    val adMs: Long,
) {
    fun stretch() = Stretch(episodeId, startMs, endMs, heardMs, speedMs, silenceMs, adMs)

    companion object {
        fun of(s: Stretch) = ListeningEntity(s.episodeId, s.startMs, s.endMs, s.heardMs, s.speedMs, s.silenceMs, s.adMs)
    }
}

@Dao
interface ListeningDao {
    /** The same stretch again, longer by now, replaces itself. */
    @Upsert
    suspend fun save(row: ListeningEntity)

    @Query("SELECT * FROM listening WHERE endMs >= :sinceMs ORDER BY startMs")
    fun observeSince(sinceMs: Long): Flow<List<ListeningEntity>>

    @Query("DELETE FROM listening")
    suspend fun forget()
}
