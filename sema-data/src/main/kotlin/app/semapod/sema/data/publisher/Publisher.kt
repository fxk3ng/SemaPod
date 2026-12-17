/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.publisher

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import app.semapod.sema.data.library.EpisodeEntity
import kotlinx.coroutines.flow.Flow

/**
 * Publisher chapters (P2.0 JSON or ID3 CHAP), one row per chapter (PLAN S1-07). These are the SEM's PUBLISHER
 * chapters; S2-01 adds AI/USER chapters next to them.
 */
@Entity(
    tableName = "publisher_chapter",
    primaryKeys = ["episodeId", "startMs"],
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PublisherChapterEntity(
    val episodeId: Long,
    val startMs: Long,
    val endMs: Long?,
    val title: String,
    val url: String?,
    val imageUrl: String?,
    /** false: a P2.0 hidden chapter (artwork/link change only), not listed. */
    val toc: Boolean,
)

/** One timed transcript segment (cue / paragraph / speaker turn), in order. Word rows arrive with S2-01's SEM. */
@Entity(
    tableName = "publisher_transcript_segment",
    primaryKeys = ["episodeId", "idx"],
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PublisherSegmentEntity(
    val episodeId: Long,
    val idx: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String?,
)

/**
 * Full-text index over publisher transcript segments (S2-10), so episodes are searchable before analysis. A plain
 * FTS4 table holding its own copy of the text: the segment table has no INTEGER PRIMARY KEY, and its implicit rowids
 * may change on VACUUM, which would silently break an external-content index. [PublisherDao.save] keeps it in step.
 */
@Fts4(
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=2"],
    notIndexed = ["episodeId", "idx"],
)
@Entity(tableName = "publisher_segment_fts")
data class PublisherSegmentFts(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowid") val rowId: Long = 0,
    val episodeId: Long,
    val idx: Int,
    val text: String,
)

/** Where chapters/transcript came from, so the importer neither refetches nor misses a later download. */
enum class ChapterOrigin { NONE, JSON, PSC, ID3 }

@Entity(
    tableName = "publisher_import",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PublisherImportEntity(
    @PrimaryKey val episodeId: Long,
    /** What the stored chapters came from. */
    val chapters: ChapterOrigin,
    /** The feed's chapters file was fetched (or there is none, or it is permanently broken): don't fetch again. */
    val chaptersJsonDone: Boolean,
    /** The ID3 tag of a downloaded file was read (stream-only episodes are checked again after a download). */
    val id3Checked: Boolean,
    /** Same as [chaptersJsonDone] for the transcript candidates. */
    val transcriptDone: Boolean,
    /** URL of the imported transcript, null if none could be used. */
    val transcriptUrl: String?,
    /** `WordTiming` name of the imported transcript. */
    val transcriptTiming: String?,
    val importedAtMs: Long,
    /** Last failure, for logs/diagnostics only (never shown raw to users). */
    val lastError: String?,
)

@Dao
@Suppress("TooManyFunctions") // Room needs a function per statement; save() must run them in one transaction
abstract class PublisherDao {
    @Query("SELECT * FROM publisher_import WHERE episodeId = :episodeId")
    abstract suspend fun importState(episodeId: Long): PublisherImportEntity?

    @Query("SELECT * FROM publisher_chapter WHERE episodeId = :episodeId ORDER BY startMs")
    abstract fun observeChapters(episodeId: Long): Flow<List<PublisherChapterEntity>>

    @Query("SELECT * FROM publisher_chapter WHERE episodeId = :episodeId ORDER BY startMs")
    abstract suspend fun chapters(episodeId: Long): List<PublisherChapterEntity>

    @Query("SELECT * FROM publisher_transcript_segment WHERE episodeId = :episodeId ORDER BY idx")
    abstract fun observeSegments(episodeId: Long): Flow<List<PublisherSegmentEntity>>

    @Query("SELECT * FROM publisher_transcript_segment WHERE episodeId = :episodeId ORDER BY idx")
    abstract suspend fun segments(episodeId: Long): List<PublisherSegmentEntity>

    /** Replaces everything imported for one episode in one transaction; null lists keep what's stored. */
    @Transaction
    open suspend fun save(
        state: PublisherImportEntity,
        chapters: List<PublisherChapterEntity>?,
        segments: List<PublisherSegmentEntity>?,
    ) {
        if (chapters != null) {
            deleteChapters(state.episodeId)
            insertChapters(chapters)
        }
        if (segments != null) {
            deleteSegments(state.episodeId)
            insertSegments(segments)
            deleteSegmentIndex(state.episodeId)
            deleteOrphanedSegmentIndex()
            insertSegmentIndex(
                segments.map {
                    PublisherSegmentFts(episodeId = it.episodeId, idx = it.idx, text = it.text)
                },
            )
        }
        saveState(state)
    }

    @Upsert
    protected abstract suspend fun saveState(state: PublisherImportEntity)

    @Query("DELETE FROM publisher_chapter WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteChapters(episodeId: Long)

    @Insert
    protected abstract suspend fun insertChapters(chapters: List<PublisherChapterEntity>)

    @Query("DELETE FROM publisher_transcript_segment WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteSegments(episodeId: Long)

    @Insert
    protected abstract suspend fun insertSegments(segments: List<PublisherSegmentEntity>)

    @Query("DELETE FROM publisher_segment_fts WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteSegmentIndex(episodeId: Long)

    /** Episodes deleted since (unsubscribe cascades to segments, not to this virtual table). */
    @Query("DELETE FROM publisher_segment_fts WHERE episodeId NOT IN (SELECT id FROM episode)")
    protected abstract suspend fun deleteOrphanedSegmentIndex()

    @Insert
    protected abstract suspend fun insertSegmentIndex(rows: List<PublisherSegmentFts>)
}
