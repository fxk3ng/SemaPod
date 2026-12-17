/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.ChunkEmbedding
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.EpisodeSummary
import app.semapod.sema.core.sem.SemEntity
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.SemanticEpisodeModel
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance

/** Test double of the persisted SEM: survives a "kill" because the test keeps the instance, like the DB file. */
class InMemorySem : SemRepository {
    private val models = mutableMapOf<Long, SemanticEpisodeModel>()

    private fun update(id: Long, stage: StageRecord?, f: (SemanticEpisodeModel) -> SemanticEpisodeModel) {
        val m = f(models[id] ?: SemanticEpisodeModel(id))
        models[id] = if (stage == null) m else m.copy(stages = m.stages + (stage.stage to stage))
    }

    override suspend fun stages(episodeId: Long) = models[episodeId]?.stages.orEmpty()

    override suspend fun load(episodeId: Long) = models[episodeId] ?: SemanticEpisodeModel(episodeId)

    override suspend fun saveStage(episodeId: Long, stage: StageRecord) = update(episodeId, stage) { it }

    private val artifacts = mutableMapOf<Pair<Long, String>, String>()

    override suspend fun saveArtifact(episodeId: Long, key: String, payload: String, stage: StageRecord) {
        artifacts[episodeId to key] = payload
        update(episodeId, stage) { it }
    }

    override suspend fun artifact(episodeId: Long, key: String): String? = artifacts[episodeId to key]

    override suspend fun saveWords(episodeId: Long, words: List<SemWord>, stage: StageRecord) =
        update(episodeId, stage) { it.copy(words = words) }

    override suspend fun saveUtterances(episodeId: Long, utterances: List<Utterance>, stage: StageRecord) =
        update(episodeId, stage) { it.copy(utterances = utterances) }

    override suspend fun saveMerged(
        episodeId: Long,
        words: List<SemWord>,
        utterances: List<Utterance>,
        speakers: List<SemSpeaker>,
        stage: StageRecord,
    ) = update(episodeId, stage) { it.copy(words = words, utterances = utterances, speakers = speakers) }

    override suspend fun saveSpeakers(episodeId: Long, speakers: List<SemSpeaker>, stage: StageRecord) =
        update(episodeId, stage) { it.copy(speakers = speakers) }

    override suspend fun saveChapters(
        episodeId: Long,
        source: ChapterSource,
        chapters: List<Chapter>,
        stage: StageRecord?,
    ) = update(episodeId, stage) { m -> m.copy(chapters = m.chapters.filter { it.source != source } + chapters) }

    override suspend fun saveAds(episodeId: Long, ads: List<AdSegment>, stage: StageRecord) =
        update(episodeId, stage) { m -> m.copy(ads = m.ads.filter { it.type == AdType.DAI } + ads) }

    override suspend fun saveSynced(
        episodeId: Long,
        words: List<SemWord>,
        daiAds: List<AdSegment>,
        artifactKey: String,
        payload: String,
        stage: StageRecord,
    ) {
        artifacts[episodeId to artifactKey] = payload
        update(episodeId, stage) { sem ->
            sem.copy(words = words, ads = (sem.ads.filter { it.type != AdType.DAI } + daiAds).sortedBy { it.startMs })
        }
    }

    override suspend fun saveEntities(episodeId: Long, entities: List<SemEntity>, stage: StageRecord) =
        update(episodeId, stage) { it.copy(entities = entities) }

    override suspend fun saveSummary(episodeId: Long, summary: EpisodeSummary, stage: StageRecord) =
        update(episodeId, stage) { it.copy(summary = summary) }

    override suspend fun saveSummaries(
        episodeId: Long,
        aiChapters: List<Chapter>?,
        summary: EpisodeSummary,
        stage: StageRecord,
    ) = update(episodeId, stage) { m ->
        val chapters = aiChapters?.let { ai -> m.chapters.filter { it.source != ChapterSource.AI } + ai } ?: m.chapters
        m.copy(chapters = chapters, summary = summary)
    }

    override suspend fun saveEmbeddings(
        episodeId: Long,
        kind: EmbeddingKind,
        embeddings: List<ChunkEmbedding>,
        stage: StageRecord,
    ) = update(episodeId, stage) { m -> m.copy(embeddings = m.embeddings.filter { it.kind != kind } + embeddings) }
}

class InMemoryChunks : ChunkStore {
    val data = mutableMapOf<Pair<Long, StageId>, MutableMap<Int, String>>()
    var puts = 0

    override suspend fun chunks(episodeId: Long, stage: StageId): Map<Int, String> =
        data[episodeId to stage].orEmpty().toMap()

    override suspend fun put(episodeId: Long, stage: StageId, idx: Int, payload: String) {
        data.getOrPut(episodeId to stage) { mutableMapOf() }[idx] = payload
        puts++
    }

    override suspend fun clear(episodeId: Long, stage: StageId) {
        data.remove(episodeId to stage)
    }
}
