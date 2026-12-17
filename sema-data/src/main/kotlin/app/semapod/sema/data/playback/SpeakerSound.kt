/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.playback

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Query
import androidx.room.Upsert
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.flow.Flow

/**
 * How the listener wants one voice of a podcast to sound (S3-06). [voice] is the speaker's name where it is known,
 * so a host's setting holds for every episode, else [unnamed]: the speaker of that one episode.
 */
@Entity(
    tableName = "speaker_sound",
    primaryKeys = ["podcastId", "voice"],
    foreignKeys = [ForeignKey(PodcastEntity::class, ["id"], ["podcastId"], onDelete = ForeignKey.CASCADE)],
)
data class SpeakerSoundEntity(
    val podcastId: Long,
    val voice: String,
    val trimDb: Float = 0f,
    val highPassHz: Float = 0f,
    val presenceDb: Float = 0f,
    val deEssDb: Float = 0f,
    /** Compressor ratio; 1 = off. */
    val ratio: Float = 1f,
) {
    companion object {
        fun unnamed(episodeId: Long, speakerId: String) = "#$episodeId/$speakerId"
    }
}

@Dao
interface SpeakerSoundDao {
    @Query(
        "SELECT s.* FROM speaker_sound s JOIN episode e ON e.podcastId = s.podcastId WHERE e.id = :episodeId",
    )
    fun observeForEpisode(episodeId: Long): Flow<List<SpeakerSoundEntity>>

    @Upsert
    suspend fun save(row: SpeakerSoundEntity)

    @Query("DELETE FROM speaker_sound WHERE podcastId = :podcastId AND voice = :voice")
    suspend fun delete(podcastId: Long, voice: String)
}
