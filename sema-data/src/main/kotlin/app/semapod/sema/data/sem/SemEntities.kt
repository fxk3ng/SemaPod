/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.EntityType
import app.semapod.sema.data.library.EpisodeEntity

/*
 * SEM storage (PLAN S2-01, ADR-011). One table per stage output, all keyed by episode and deleted with it
 * (CASCADE), plus `sem_stage` recording which model and input produced each part. Publisher chapters stay in
 * `publisher_chapter`; `sem_chapter` holds AI and USER chapters.
 */

private const val EPISODE = "episodeId"

@Entity(
    tableName = "sem_stage",
    primaryKeys = ["episodeId", "stage"],
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
)
data class SemStageEntity(
    val episodeId: Long,
    val stage: String,
    val modelId: String,
    val stageVersion: Int,
    val inputHash: String,
    val completedAtMs: Long,
)

/** Intermediate stage output (VAD regions, language windows), see `SemRepository.saveArtifact`. */
@Entity(
    tableName = "sem_artifact",
    primaryKeys = ["episodeId", "key"],
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
)
data class SemArtifactEntity(val episodeId: Long, val key: String, val payload: String)

/** A finished chunk of a stage that isn't complete yet (S2-02 checkpoints); dropped when the stage completes. */
@Entity(
    tableName = "sem_chunk",
    primaryKeys = ["episodeId", "stage", "idx"],
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
)
data class SemChunkEntity(val episodeId: Long, val stage: String, val idx: Int, val payload: String)

@Entity(
    tableName = "sem_word",
    primaryKeys = ["episodeId", "idx"],
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
)
data class SemWordEntity(
    val episodeId: Long,
    val idx: Int,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val conf: Float,
    val speakerId: String?,
    val lang: String?,
    /** Publisher transcript speaker name (S2-05); null for ASR words. */
    @ColumnInfo(defaultValue = "NULL") val sourceSpeaker: String? = null,
)

/**
 * Speaker turns with text. An explicit INTEGER PRIMARY KEY because the full-text index refers to rows by rowid,
 * and VACUUM (also `VACUUM INTO`, S1-09 backups) may renumber implicit rowids.
 */
@Entity(
    tableName = "sem_utterance",
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["episodeId", "idx"], unique = true)],
)
data class SemUtteranceEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val episodeId: Long,
    val idx: Int,
    val speakerId: String,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val firstWord: Int,
    val lastWord: Int,
)

/**
 * Full-text index over utterance text. Room keeps it in step with `sem_utterance` through triggers. FTS4,
 * because Android's platform SQLite has no FTS5 module (checked on API 36 and in Robolectric; ADR-011).
 * unicode61 with remove_diacritics=2 makes "cafe" find "café" (SQLite ≥ 3.27; minSdk 31 ships 3.32).
 */
@Fts4(
    contentEntity = SemUtteranceEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=2"],
)
@Entity(tableName = "sem_utterance_fts")
data class SemUtteranceFts(@PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long, val text: String)

@Entity(
    tableName = "sem_speaker",
    primaryKeys = ["episodeId", "speakerId"],
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
)
data class SemSpeakerEntity(
    val episodeId: Long,
    val speakerId: String,
    /** Little-endian float32, unit length (`Vector.toBytes`). */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val embedding: ByteArray?,
    val label: String?,
    val personId: Long?,
    val talkTimeMs: Long,
    val integratedLufs: Double?,
    val loudnessRangeLu: Double?,
    val truePeakDbtp: Double?,
) {
    override fun equals(other: Any?): Boolean = other is SemSpeakerEntity &&
        copy(embedding = null) == other.copy(embedding = null) &&
        embedding.contentEqualsNullable(other.embedding)

    override fun hashCode(): Int = 31 * copy(embedding = null).hashCode() + (embedding?.contentHashCode() ?: 0)
}

@Entity(
    tableName = "sem_chapter",
    primaryKeys = ["episodeId", "source", "startMs"],
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
)
data class SemChapterEntity(
    val episodeId: Long,
    /** AI or USER; never PUBLISHER (those live in `publisher_chapter`). */
    val source: ChapterSource,
    val startMs: Long,
    val endMs: Long?,
    val title: String,
    val summary: String?,
)

@Entity(
    tableName = "sem_ad",
    primaryKeys = ["episodeId", "startMs"],
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
)
data class SemAdEntity(
    val episodeId: Long,
    val startMs: Long,
    val endMs: Long,
    val type: AdType,
    val sponsor: String?,
    val confidence: Float,
    /** Comma-separated detector names. */
    val signals: String,
)

@Entity(
    tableName = "sem_entity",
    primaryKeys = ["episodeId", "idx"],
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
    indices = [Index("name"), Index("wikidataId")],
)
data class SemEntityEntity(
    val episodeId: Long,
    val idx: Int,
    val type: EntityType,
    val name: String,
    val wikidataId: String?,
)

@Entity(
    tableName = "sem_entity_mention",
    primaryKeys = ["episodeId", "entityIdx", "startMs"],
    foreignKeys = [
        ForeignKey(
            SemEntityEntity::class,
            ["episodeId", "idx"],
            ["episodeId", "entityIdx"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SemMentionEntity(val episodeId: Long, val entityIdx: Int, val startMs: Long, val endMs: Long)

@Entity(
    tableName = "sem_summary",
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
)
data class SemSummaryEntity(
    @PrimaryKey val episodeId: Long,
    /** One bullet per line. */
    val tldr: String,
    val summary: String?,
    /** One topic per line. */
    val keyTopics: String,
    val lang: String?,
    /** [app.semapod.sema.core.sem.SummaryCodec] JSON (S2-08). */
    @ColumnInfo(defaultValue = "'[]'") val quotes: String = "[]",
    @ColumnInfo(defaultValue = "'[]'") val chapterNotes: String = "[]",
)

/**
 * Embedding vectors for brute-force cosine search ([SemVectorStore]). `modelId` + `dim` are per row: vectors of
 * different models are never compared. Explicit rowid for stable paging.
 */
@Entity(
    tableName = "sem_embedding",
    foreignKeys = [ForeignKey(EpisodeEntity::class, ["id"], [EPISODE], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["episodeId", "kind", "idx"], unique = true), Index(value = ["modelId", "kind"])],
)
data class SemEmbeddingEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val episodeId: Long,
    val kind: EmbeddingKind,
    val idx: Int,
    val startMs: Long,
    val endMs: Long,
    val modelId: String,
    val dim: Int,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vector: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is SemEmbeddingEntity && rowId == other.rowId && episodeId == other.episodeId && kind == other.kind &&
            idx == other.idx && modelId == other.modelId && vector.contentEquals(other.vector)

    override fun hashCode(): Int = 31 * rowId.hashCode() + vector.contentHashCode()
}

private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean =
    if (this == null || other == null) this === other else contentEquals(other)
