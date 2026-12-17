/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import app.semapod.sema.core.pipeline.ChunkStore
import app.semapod.sema.core.pipeline.SemRepository
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.PreliminaryTranscript
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.ChunkEmbedding
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.EpisodeSummary
import app.semapod.sema.core.sem.FtsQuery
import app.semapod.sema.core.sem.LoudnessStats
import app.semapod.sema.core.sem.Mention
import app.semapod.sema.core.sem.SemEntity
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.SemanticEpisodeModel
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.SummaryCodec
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.sem.Vector
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/** SEM read/write in sema-core types (PLAN S2-01). Pipeline stages write through here; features read. */
@Suppress("TooManyFunctions") // one writer per SEM part, mirroring SemDao
class SemStore(private val dao: SemDao) : SemRepository {
    /**
     * Speaker-less lines while an analysis runs, before MERGE writes utterances (S2-11): from the ASR checkpoints
     * during ASR, then from the stored words. Never empty in between: ASR saves its words before the runner clears
     * the checkpoints. Empty when neither exists.
     */
    fun observePreliminary(episodeId: Long): Flow<List<Utterance>> =
        // The two tables only trigger; both are read in one transaction. Combining the two flows' own results
        // could pair the cleared checkpoints with words not re-read yet, and the transcript would flash blank.
        merge(dao.observeWords(episodeId).map { }, dao.observeChunks(episodeId, StageId.ASR.key).map { })
            .conflate()
            .map { dao.preliminary(episodeId, StageId.ASR.key) }
            .map { rows ->
                if (rows.words.isNotEmpty()) {
                    PreliminaryTranscript.fromWords(rows.words.map { SemWord(it.text, it.startMs, it.endMs, it.conf) })
                } else {
                    PreliminaryTranscript.fromAsrChunks(rows.chunks.associate { it.idx to it.payload })
                }
            }
            .distinctUntilChanged()

    /**
     * The parts the transcript screen shows (utterances, speakers, chapters, summary), live: it updates while the
     * pipeline writes (S2-11) and after the user edits chapters.
     */
    fun observeTranscript(episodeId: Long): Flow<SemanticEpisodeModel> = combine(
        dao.observeUtterances(episodeId),
        dao.observeSpeakers(episodeId),
        dao.observeChapters(episodeId),
        dao.observeSummary(episodeId),
    ) { u, s, c, sum ->
        SemanticEpisodeModel(
            episodeId = episodeId,
            utterances = u.map { it.toModel() },
            speakers = s.map { it.toModel() },
            chapters = c.map { it.toModel() },
            summary = sum?.toModel(),
        )
    }

    override suspend fun load(episodeId: Long): SemanticEpisodeModel {
        val mentions = dao.mentions(episodeId).groupBy({ it.entityIdx }, { Mention(it.startMs, it.endMs) })
        return SemanticEpisodeModel(
            episodeId = episodeId,
            words = dao.words(episodeId).map {
                SemWord(it.text, it.startMs, it.endMs, it.conf, it.speakerId, it.lang, it.sourceSpeaker)
            },
            utterances = dao.utterances(episodeId).map { it.toModel() },
            speakers = dao.speakers(episodeId).map { it.toModel() },
            chapters = dao.chapters(episodeId).map { it.toModel() },
            ads = dao.ads(episodeId).map {
                AdSegment(it.startMs, it.endMs, it.type, it.sponsor, it.confidence, it.signals.splitToSet(','))
            },
            entities = dao.entities(episodeId).map {
                SemEntity(it.type, it.name, mentions[it.idx].orEmpty(), it.wikidataId)
            },
            summary = dao.summary(episodeId)?.toModel(),
            embeddings = dao.embeddings(episodeId).map {
                ChunkEmbedding(it.kind, it.idx, it.startMs, it.endMs, Vector.fromBytes(it.vector))
            },
            stages = dao.stages(episodeId).associate { it.stage to it.toModel() },
        )
    }

    override suspend fun stages(episodeId: Long): Map<String, StageRecord> =
        dao.stages(episodeId).associate { it.stage to it.toModel() }

    override suspend fun saveStage(episodeId: Long, stage: StageRecord) = dao.saveStage(stage.toEntity(episodeId))

    override suspend fun saveArtifact(episodeId: Long, key: String, payload: String, stage: StageRecord) =
        dao.saveArtifact(SemArtifactEntity(episodeId, key, payload), stage.toEntity(episodeId))

    /** S3-03d: the listener's choices under [key]; kept when the episode is analysed again. */
    suspend fun saveChoice(episodeId: Long, key: String, payload: String) =
        dao.saveChoice(SemArtifactEntity(episodeId, key, payload))

    fun observeArtifact(episodeId: Long, key: String): Flow<String?> = dao.observeArtifact(episodeId, key)

    override suspend fun artifact(episodeId: Long, key: String): String? = dao.artifact(episodeId, key)

    override suspend fun saveWords(episodeId: Long, words: List<SemWord>, stage: StageRecord) =
        dao.replaceWords(episodeId, wordRows(episodeId, words), stage.toEntity(episodeId))

    override suspend fun saveUtterances(episodeId: Long, utterances: List<Utterance>, stage: StageRecord) =
        dao.replaceUtterances(episodeId, utteranceRows(episodeId, utterances), stage.toEntity(episodeId))

    override suspend fun saveSpeakers(episodeId: Long, speakers: List<SemSpeaker>, stage: StageRecord) =
        dao.replaceSpeakers(episodeId, speakerRows(episodeId, speakers), stage.toEntity(episodeId))

    override suspend fun saveMerged(
        episodeId: Long,
        words: List<SemWord>,
        utterances: List<Utterance>,
        speakers: List<SemSpeaker>,
        stage: StageRecord,
    ) = dao.replaceMerged(
        episodeId,
        wordRows(episodeId, words),
        utteranceRows(episodeId, utterances),
        speakerRows(episodeId, speakers),
        stage.toEntity(episodeId),
    )

    private fun wordRows(episodeId: Long, words: List<SemWord>) = words.mapIndexed { i, w ->
        SemWordEntity(episodeId, i, w.text, w.startMs, w.endMs, w.conf, w.speakerId, w.lang, w.sourceSpeaker)
    }

    private fun utteranceRows(episodeId: Long, utterances: List<Utterance>) = utterances.mapIndexed { i, u ->
        SemUtteranceEntity(
            episodeId = episodeId,
            idx = i,
            speakerId = u.speakerId,
            startMs = u.startMs,
            endMs = u.endMs,
            text = u.text,
            firstWord = u.firstWord,
            lastWord = u.lastWord,
        )
    }

    private fun speakerRows(episodeId: Long, speakers: List<SemSpeaker>) = speakers.map {
        SemSpeakerEntity(
            episodeId = episodeId,
            speakerId = it.id,
            embedding = it.embedding?.toBytes(),
            label = it.label,
            personId = it.personId,
            talkTimeMs = it.talkTimeMs,
            integratedLufs = it.loudness?.integratedLufs,
            loudnessRangeLu = it.loudness?.loudnessRangeLu,
            truePeakDbtp = it.loudness?.truePeakDbtp,
        )
    }

    /** AI chapters from the pipeline ([stage] set) or the user's edits (`source = USER`, no stage). */
    override suspend fun saveChapters(
        episodeId: Long,
        source: ChapterSource,
        chapters: List<Chapter>,
        stage: StageRecord?,
    ) = dao.replaceChapters(
        episodeId,
        source,
        chapters.map { SemChapterEntity(episodeId, source, it.startMs, it.endMs, it.title, it.summary) },
        stage?.toEntity(episodeId),
    )

    override suspend fun saveAds(episodeId: Long, ads: List<AdSegment>, stage: StageRecord) =
        dao.replaceAds(episodeId, adRows(episodeId, ads), stage.toEntity(episodeId))

    override suspend fun saveSynced(
        episodeId: Long,
        words: List<SemWord>,
        daiAds: List<AdSegment>,
        artifactKey: String,
        payload: String,
        stage: StageRecord,
    ) = dao.replaceSynced(
        episodeId,
        wordRows(episodeId, words),
        adRows(episodeId, daiAds),
        SemArtifactEntity(episodeId, artifactKey, payload),
        stage.toEntity(episodeId),
    )

    private fun adRows(episodeId: Long, ads: List<AdSegment>) = ads.map {
        require(it.signals.none { s -> ',' in s }) { "signal names must not contain commas" }
        SemAdEntity(
            episodeId,
            it.startMs,
            it.endMs,
            it.type,
            it.sponsor,
            it.confidence,
            it.signals.sorted().joinToString(","),
        )
    }

    override suspend fun saveEntities(episodeId: Long, entities: List<SemEntity>, stage: StageRecord) =
        dao.replaceEntities(
            episodeId,
            entities.mapIndexed { i, e -> SemEntityEntity(episodeId, i, e.type, e.name, e.wikidataId) },
            entities.flatMapIndexed { i, e ->
                e.mentions.distinctBy { it.startMs }.map { SemMentionEntity(episodeId, i, it.startMs, it.endMs) }
            },
            stage.toEntity(episodeId),
        )

    override suspend fun saveSummary(episodeId: Long, summary: EpisodeSummary, stage: StageRecord) =
        dao.saveSummary(summaryRow(episodeId, summary), stage.toEntity(episodeId))

    override suspend fun saveSummaries(
        episodeId: Long,
        aiChapters: List<Chapter>?,
        summary: EpisodeSummary,
        stage: StageRecord,
    ) = dao.saveSummaries(
        episodeId,
        aiChapters?.map { SemChapterEntity(episodeId, ChapterSource.AI, it.startMs, it.endMs, it.title, it.summary) },
        summaryRow(episodeId, summary),
        stage.toEntity(episodeId),
    )

    private fun summaryRow(episodeId: Long, summary: EpisodeSummary): SemSummaryEntity {
        require(summary.tldr.none { '\n' in it } && summary.keyTopics.none { '\n' in it }) { "one line per item" }
        return SemSummaryEntity(
            episodeId = episodeId,
            tldr = summary.tldr.joinToString("\n"),
            summary = summary.summary,
            keyTopics = summary.keyTopics.joinToString("\n"),
            lang = summary.lang,
            quotes = SummaryCodec.quotes(summary.quotes),
            chapterNotes = SummaryCodec.notes(summary.chapterNotes),
        )
    }

    override suspend fun saveEmbeddings(
        episodeId: Long,
        kind: EmbeddingKind,
        embeddings: List<ChunkEmbedding>,
        stage: StageRecord,
    ) {
        require(embeddings.all { it.kind == kind }) { "all embeddings must be $kind" }
        require(embeddings.map { it.vector.dim }.distinct().size <= 1) { "mixed dimensions" }
        dao.replaceEmbeddings(
            episodeId,
            kind,
            embeddings.map {
                SemEmbeddingEntity(
                    episodeId = episodeId,
                    kind = kind,
                    idx = it.idx,
                    startMs = it.startMs,
                    endMs = it.endMs,
                    modelId = stage.modelId,
                    dim = it.vector.dim,
                    vector = it.vector.toBytes(),
                )
            },
            stage.toEntity(episodeId),
        )
    }

    /** Full-text search over transcripts; [episodeId] limits it to one episode (S2-09 "search in episode"). */
    suspend fun search(userText: String, episodeId: Long? = null, limit: Int = DEFAULT_LIMIT): List<UtteranceHit> {
        val match = FtsQuery.build(userText) ?: return emptyList()
        return if (episodeId ==
            null
        ) {
            dao.searchUtterances(match, limit)
        } else {
            dao.searchUtterancesIn(episodeId, match, limit)
        }
    }

    suspend fun clearAnalysis(episodeId: Long) = dao.clearAnalysis(episodeId)

    private companion object {
        const val DEFAULT_LIMIT = 50
    }
}

private fun SemUtteranceEntity.toModel() = Utterance(speakerId, startMs, endMs, text, firstWord, lastWord)

private fun SemSpeakerEntity.toModel() = SemSpeaker(
    id = speakerId,
    embedding = embedding?.let(Vector::fromBytes),
    label = label,
    personId = personId,
    talkTimeMs = talkTimeMs,
    loudness = if (integratedLufs == null && loudnessRangeLu == null && truePeakDbtp == null) {
        null
    } else {
        LoudnessStats(integratedLufs, loudnessRangeLu, truePeakDbtp)
    },
)

private fun SemSummaryEntity.toModel() = EpisodeSummary(
    tldr.lines().filter(String::isNotBlank),
    summary,
    keyTopics.lines().filter(String::isNotBlank),
    lang,
    SummaryCodec.quotes(quotes),
    SummaryCodec.notes(chapterNotes),
)

private fun SemChapterEntity.toModel() = Chapter(startMs, endMs, title, source, summary)

private fun SemStageEntity.toModel() = StageRecord(stage, modelId, stageVersion, inputHash, completedAtMs)

private fun StageRecord.toEntity(episodeId: Long) =
    SemStageEntity(episodeId, stage, modelId, stageVersion, inputHash, completedAtMs)

private fun String.splitToSet(separator: Char): Set<String> = if (isEmpty()) emptySet() else split(separator).toSet()

/** [ChunkStore] on `sem_chunk`: one row per finished chunk, so each checkpoint is a single atomic write. */
class SemChunkStore(private val dao: SemDao) : ChunkStore {
    override suspend fun chunks(episodeId: Long, stage: StageId): Map<Int, String> =
        dao.chunks(episodeId, stage.key).associate { it.idx to it.payload }

    override suspend fun put(episodeId: Long, stage: StageId, idx: Int, payload: String) =
        dao.putChunk(SemChunkEntity(episodeId, stage.key, idx, payload))

    override suspend fun clear(episodeId: Long, stage: StageId) = dao.clearChunks(episodeId, stage.key)
}
