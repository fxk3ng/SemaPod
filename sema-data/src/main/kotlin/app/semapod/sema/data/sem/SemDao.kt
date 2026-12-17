/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.EmbeddingKind
import kotlinx.coroutines.flow.Flow

/** One full-text hit: the utterance and a snippet with the matched terms between [ and ]. */
data class UtteranceHit(
    val episodeId: Long,
    val idx: Int,
    val speakerId: String,
    val startMs: Long,
    val endMs: Long,
    val snippet: String,
)

/**
 * Raw SEM rows. Each `replace…` swaps one stage's output for an episode and records its [SemStageEntity] in the
 * same transaction, so a reader never sees a stage's rows without its provenance (or the reverse).
 * Feature code goes through [SemStore], which maps to the sema-core types.
 */
@Dao
@Suppress("TooManyFunctions") // one read and one replace per SEM part; splitting would scatter the transactions
abstract class SemDao {
    @Upsert
    protected abstract suspend fun upsertStage(stage: SemStageEntity)

    /** A stage without SEM rows of its own (DECODE, or a stage that decided to skip). */
    @Upsert
    abstract suspend fun saveStage(stage: SemStageEntity)

    // --- stage artifacts (S2-04)

    @Upsert
    protected abstract suspend fun upsertArtifact(row: SemArtifactEntity)

    @Transaction
    open suspend fun saveArtifact(row: SemArtifactEntity, stage: SemStageEntity) {
        upsertArtifact(row)
        upsertStage(stage)
    }

    @Query("SELECT payload FROM sem_artifact WHERE episodeId = :episodeId AND `key` = :key")
    abstract suspend fun artifact(episodeId: Long, key: String): String?

    /** S3-03b: the [key] artifacts of the show's other episodes, newest episode first. */
    @Query(
        "SELECT a.payload FROM sem_artifact a JOIN episode e ON e.id = a.episodeId " +
            "WHERE e.podcastId = :podcastId AND a.`key` = :key AND a.episodeId != :except " +
            "ORDER BY e.pubDateMs DESC, e.id DESC LIMIT :limit",
    )
    abstract suspend fun showArtifacts(podcastId: Long, key: String, except: Long, limit: Int): List<String>

    @Query("SELECT payload FROM sem_artifact WHERE episodeId = :episodeId AND `key` = :key")
    abstract fun observeArtifact(episodeId: Long, key: String): kotlinx.coroutines.flow.Flow<String?>

    /** S3-03d: what the listener chose ("names_user"), and the audio heard (S5-55): no stage record comes with it. */
    open suspend fun saveChoice(row: SemArtifactEntity) = upsertArtifact(row)

    @Query("DELETE FROM sem_artifact WHERE episodeId = :episodeId AND `key` != 'names_user'")
    protected abstract suspend fun deleteArtifacts(episodeId: Long)

    // --- per-chunk checkpoints of unfinished stages (S2-02)

    @Query("SELECT * FROM sem_chunk WHERE episodeId = :episodeId AND stage = :stage")
    abstract suspend fun chunks(episodeId: Long, stage: String): List<SemChunkEntity>

    @Query("SELECT * FROM sem_chunk WHERE episodeId = :episodeId AND stage = :stage ORDER BY idx")
    abstract fun observeChunks(episodeId: Long, stage: String): Flow<List<SemChunkEntity>>

    @Upsert
    abstract suspend fun putChunk(chunk: SemChunkEntity)

    @Query("DELETE FROM sem_chunk WHERE episodeId = :episodeId AND stage = :stage")
    abstract suspend fun clearChunks(episodeId: Long, stage: String)

    @Query("SELECT * FROM sem_stage WHERE episodeId = :episodeId")
    abstract suspend fun stages(episodeId: Long): List<SemStageEntity>

    @Query("SELECT * FROM sem_stage WHERE episodeId = :episodeId")
    abstract fun observeStages(episodeId: Long): Flow<List<SemStageEntity>>

    // --- words

    @Query("DELETE FROM sem_word WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteWords(episodeId: Long)

    @Insert
    protected abstract suspend fun insertWords(rows: List<SemWordEntity>)

    @Transaction
    open suspend fun replaceWords(episodeId: Long, rows: List<SemWordEntity>, stage: SemStageEntity) {
        deleteWords(episodeId)
        insertWords(rows)
        upsertStage(stage)
    }

    @Query("SELECT * FROM sem_word WHERE episodeId = :episodeId ORDER BY idx")
    abstract suspend fun words(episodeId: Long): List<SemWordEntity>

    /** Words and a stage's checkpoints as of one moment (see `SemStore.observePreliminary`). */
    @Transaction
    open suspend fun preliminary(episodeId: Long, stage: String): PreliminaryRows =
        PreliminaryRows(words(episodeId), chunks(episodeId, stage))

    // --- utterances (+ full-text index via Room's triggers)

    @Query("DELETE FROM sem_utterance WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteUtterances(episodeId: Long)

    @Insert
    protected abstract suspend fun insertUtterances(rows: List<SemUtteranceEntity>)

    @Transaction
    open suspend fun replaceUtterances(episodeId: Long, rows: List<SemUtteranceEntity>, stage: SemStageEntity) {
        deleteUtterances(episodeId)
        insertUtterances(rows)
        upsertStage(stage)
    }

    @Query("SELECT * FROM sem_utterance WHERE episodeId = :episodeId ORDER BY idx")
    abstract suspend fun utterances(episodeId: Long): List<SemUtteranceEntity>

    @Query("SELECT * FROM sem_utterance WHERE episodeId = :episodeId ORDER BY idx")
    abstract fun observeUtterances(episodeId: Long): Flow<List<SemUtteranceEntity>>

    @Query("SELECT * FROM sem_word WHERE episodeId = :episodeId ORDER BY idx")
    abstract fun observeWords(episodeId: Long): Flow<List<SemWordEntity>>

    /** S2-12: any transcript of the phone's own: words stored, or [asrStage]'s windows while it still runs. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM sem_word WHERE episodeId = :episodeId) " +
            "OR EXISTS(SELECT 1 FROM sem_chunk WHERE episodeId = :episodeId AND stage = :asrStage)",
    )
    abstract fun observeHasTranscript(episodeId: Long, asrStage: String): Flow<Boolean>

    /** [match] is FTS4 MATCH syntax; build it with `FtsQuery.build` from user text. */
    @Query(
        """
        SELECT u.episodeId, u.idx, u.speakerId, u.startMs, u.endMs,
               snippet(sem_utterance_fts, '[', ']', '…', -1, 12) AS snippet
        FROM sem_utterance_fts JOIN sem_utterance u ON u.rowId = sem_utterance_fts.rowid
        WHERE sem_utterance_fts MATCH :match
        ORDER BY u.episodeId DESC, u.startMs
        LIMIT :limit
        """,
    )
    abstract suspend fun searchUtterances(match: String, limit: Int): List<UtteranceHit>

    @Query(
        """
        SELECT u.episodeId, u.idx, u.speakerId, u.startMs, u.endMs,
               snippet(sem_utterance_fts, '[', ']', '…', -1, 12) AS snippet
        FROM sem_utterance_fts JOIN sem_utterance u ON u.rowId = sem_utterance_fts.rowid
        WHERE sem_utterance_fts MATCH :match AND u.episodeId = :episodeId
        ORDER BY u.startMs
        LIMIT :limit
        """,
    )
    abstract suspend fun searchUtterancesIn(episodeId: Long, match: String, limit: Int): List<UtteranceHit>

    // --- speakers

    @Query("DELETE FROM sem_speaker WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteSpeakers(episodeId: Long)

    @Insert
    protected abstract suspend fun insertSpeakers(rows: List<SemSpeakerEntity>)

    @Transaction
    open suspend fun replaceSpeakers(episodeId: Long, rows: List<SemSpeakerEntity>, stage: SemStageEntity) {
        deleteSpeakers(episodeId)
        insertSpeakers(rows)
        upsertStage(stage)
    }

    /** MERGE's outputs together, with one stage record (see `SemRepository.saveMerged`). */
    @Transaction
    open suspend fun replaceMerged(
        episodeId: Long,
        words: List<SemWordEntity>,
        utterances: List<SemUtteranceEntity>,
        speakers: List<SemSpeakerEntity>,
        stage: SemStageEntity,
    ) {
        deleteWords(episodeId)
        insertWords(words)
        deleteUtterances(episodeId)
        insertUtterances(utterances)
        deleteSpeakers(episodeId)
        insertSpeakers(speakers)
        upsertStage(stage)
    }

    @Query("SELECT * FROM sem_speaker WHERE episodeId = :episodeId ORDER BY speakerId")
    abstract fun observeSpeakers(episodeId: Long): Flow<List<SemSpeakerEntity>>

    @Query("SELECT * FROM sem_speaker WHERE episodeId = :episodeId ORDER BY speakerId")
    abstract suspend fun speakers(episodeId: Long): List<SemSpeakerEntity>

    // --- chapters (AI and USER are replaced independently: re-running AI chaptering keeps the user's edits)

    @Query("DELETE FROM sem_chapter WHERE episodeId = :episodeId AND source = :source")
    protected abstract suspend fun deleteChapters(episodeId: Long, source: ChapterSource)

    @Insert
    protected abstract suspend fun insertChapters(rows: List<SemChapterEntity>)

    @Transaction
    open suspend fun replaceChapters(
        episodeId: Long,
        source: ChapterSource,
        rows: List<SemChapterEntity>,
        stage: SemStageEntity?,
    ) {
        require(source != ChapterSource.PUBLISHER) { "publisher chapters live in publisher_chapter" }
        require(rows.all { it.episodeId == episodeId && it.source == source }) { "rows must match episode and source" }
        deleteChapters(episodeId, source)
        insertChapters(rows)
        stage?.let { upsertStage(it) }
    }

    @Query("SELECT * FROM sem_chapter WHERE episodeId = :episodeId ORDER BY startMs")
    abstract suspend fun chapters(episodeId: Long): List<SemChapterEntity>

    @Query("SELECT * FROM sem_chapter WHERE episodeId = :episodeId ORDER BY startMs")
    abstract fun observeChapters(episodeId: Long): Flow<List<SemChapterEntity>>

    // --- ads

    @Query("DELETE FROM sem_ad WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteAds(episodeId: Long)

    @Insert
    protected abstract suspend fun insertAds(rows: List<SemAdEntity>)

    @Query("DELETE FROM sem_ad WHERE episodeId = :episodeId AND type != :keep")
    protected abstract suspend fun deleteAdsExcept(episodeId: Long, keep: AdType)

    /** The ad detector's rows; SYNC's [AdType.DAI] rows stay (they are replaced by [replaceSynced]). */
    @Transaction
    open suspend fun replaceAds(episodeId: Long, rows: List<SemAdEntity>, stage: SemStageEntity) {
        deleteAdsExcept(episodeId, AdType.DAI)
        insertAds(rows)
        upsertStage(stage)
    }

    @Query("DELETE FROM sem_ad WHERE episodeId = :episodeId AND type = :type")
    protected abstract suspend fun deleteAdsOfType(episodeId: Long, type: AdType)

    /** SYNC's outputs together, with one stage record (see `SemRepository.saveSynced`). */
    @Transaction
    open suspend fun replaceSynced(
        episodeId: Long,
        words: List<SemWordEntity>,
        daiAds: List<SemAdEntity>,
        artifact: SemArtifactEntity,
        stage: SemStageEntity,
    ) {
        deleteWords(episodeId)
        insertWords(words)
        deleteAdsOfType(episodeId, AdType.DAI)
        insertAds(daiAds)
        upsertArtifact(artifact)
        upsertStage(stage)
    }

    @Query("SELECT * FROM sem_ad WHERE episodeId = :episodeId ORDER BY startMs")
    abstract suspend fun ads(episodeId: Long): List<SemAdEntity>

    @Query("SELECT * FROM sem_ad WHERE episodeId = :episodeId ORDER BY startMs")
    abstract fun observeAds(episodeId: Long): Flow<List<SemAdEntity>>

    // --- entities

    @Query("DELETE FROM sem_entity WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteEntities(episodeId: Long)

    @Insert
    protected abstract suspend fun insertEntities(rows: List<SemEntityEntity>)

    @Insert
    protected abstract suspend fun insertMentions(rows: List<SemMentionEntity>)

    /** Mentions go with their entity (CASCADE from `sem_entity`). */
    @Transaction
    open suspend fun replaceEntities(
        episodeId: Long,
        rows: List<SemEntityEntity>,
        mentions: List<SemMentionEntity>,
        stage: SemStageEntity,
    ) {
        deleteEntities(episodeId)
        insertEntities(rows)
        insertMentions(mentions)
        upsertStage(stage)
    }

    @Query("SELECT * FROM sem_entity WHERE episodeId = :episodeId ORDER BY idx")
    abstract suspend fun entities(episodeId: Long): List<SemEntityEntity>

    @Query("SELECT * FROM sem_entity_mention WHERE episodeId = :episodeId ORDER BY entityIdx, startMs")
    abstract suspend fun mentions(episodeId: Long): List<SemMentionEntity>

    // --- summary

    @Upsert
    protected abstract suspend fun upsertSummary(row: SemSummaryEntity)

    @Transaction
    open suspend fun saveSummary(row: SemSummaryEntity, stage: SemStageEntity) {
        upsertSummary(row)
        upsertStage(stage)
    }

    @Transaction
    open suspend fun saveSummaries(
        episodeId: Long,
        aiChapters: List<SemChapterEntity>?,
        row: SemSummaryEntity,
        stage: SemStageEntity,
    ) {
        aiChapters?.let { replaceChapters(episodeId, ChapterSource.AI, it, null) }
        upsertSummary(row)
        upsertStage(stage)
    }

    @Query("SELECT * FROM sem_summary WHERE episodeId = :episodeId")
    abstract suspend fun summary(episodeId: Long): SemSummaryEntity?

    @Query("SELECT * FROM sem_summary WHERE episodeId = :episodeId")
    abstract fun observeSummary(episodeId: Long): Flow<SemSummaryEntity?>

    // --- embeddings

    @Query("DELETE FROM sem_embedding WHERE episodeId = :episodeId AND kind = :kind")
    protected abstract suspend fun deleteEmbeddings(episodeId: Long, kind: EmbeddingKind)

    @Insert
    protected abstract suspend fun insertEmbeddings(rows: List<SemEmbeddingEntity>)

    @Transaction
    open suspend fun replaceEmbeddings(
        episodeId: Long,
        kind: EmbeddingKind,
        rows: List<SemEmbeddingEntity>,
        stage: SemStageEntity,
    ) {
        deleteEmbeddings(episodeId, kind)
        insertEmbeddings(rows)
        upsertStage(stage)
    }

    @Query("SELECT * FROM sem_embedding WHERE episodeId = :episodeId ORDER BY kind, idx")
    abstract suspend fun embeddings(episodeId: Long): List<SemEmbeddingEntity>

    /** Keyset paging for [SemVectorStore]: rows after [afterRowId] in rowid order. */
    @Query(
        """
        SELECT * FROM sem_embedding
        WHERE modelId = :modelId AND kind = :kind AND rowId > :afterRowId
              AND (:episodeId IS NULL OR episodeId = :episodeId)
        ORDER BY rowId LIMIT :limit
        """,
    )
    abstract suspend fun embeddingPage(
        modelId: String,
        kind: EmbeddingKind,
        episodeId: Long?,
        afterRowId: Long,
        limit: Int,
    ): List<SemEmbeddingEntity>

    // --- whole episode

    @Query("DELETE FROM sem_stage WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteStages(episodeId: Long)

    /** S3-03d: every named speaker, to wipe a deleted person's voice from their episodes. */
    @Query("SELECT episodeId, speakerId, label FROM sem_speaker WHERE label IS NOT NULL")
    abstract suspend fun labelledSpeakers(): List<LabelledSpeaker>

    @Query("DELETE FROM sem_chunk WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteAllChunks(episodeId: Long)

    @Query("DELETE FROM sem_summary WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteSummary(episodeId: Long)

    @Query("DELETE FROM sem_embedding WHERE episodeId = :episodeId")
    protected abstract suspend fun deleteAllEmbeddings(episodeId: Long)

    @Query("DELETE FROM sem_chapter WHERE episodeId = :episodeId AND source = 'AI'")
    protected abstract suspend fun deleteAiChapters(episodeId: Long)

    /** Forgets an analysis (re-analyse from scratch). The user's own chapter edits and speaker names stay. */
    @Transaction
    open suspend fun clearAnalysis(episodeId: Long) {
        deleteWords(episodeId)
        deleteUtterances(episodeId)
        deleteSpeakers(episodeId)
        deleteAiChapters(episodeId)
        deleteAds(episodeId)
        deleteEntities(episodeId)
        deleteSummary(episodeId)
        deleteAllEmbeddings(episodeId)
        deleteStages(episodeId)
        deleteAllChunks(episodeId)
        deleteArtifacts(episodeId)
    }
}

data class LabelledSpeaker(val episodeId: Long, val speakerId: String, val label: String)

data class PreliminaryRows(val words: List<SemWordEntity>, val chunks: List<SemChunkEntity>)
