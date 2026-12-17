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

/**
 * The analysis stages (PLAN S2-02 "stages 0–10"; ADR-012): [number] is the declaration position. A stage comes after
 * everything it waits for; what may run side by side says [StageOrder] (ADR-027). Nothing stores the number; [key] is
 * what `sem_stage` stores and must never change for an existing stage.
 */
enum class StageId {
    /** 0: use the publisher transcript when there is one (S2-03). */
    SOURCE,

    /** 1: decode to 16 kHz mono PCM chunks on disk. */
    DECODE,

    /**
     * 1a: the episode's first minutes before the rest is decoded (S3-01j): remembered spots and a fast transcript of
     * the head, for pre-roll ads seconds after the download.
     */
    HEAD,

    /** 1b: speech/music per frame and silences over the whole episode, for the ad pass (S3-01f, ADR-019). */
    ACOUSTIC,

    /** 1c: remembered spots heard again, by their landmarks (S3-01g). */
    SPOTS,

    /** 2: voice activity: speech / music / silence regions. */
    VAD,

    /** 3: language per speech region. */
    LANGID,

    /** 3b: publisher transcript → this file's timeline; dynamically inserted ads found on the way (S2-03b). */
    SYNC,

    /** 4: speech recognition in 30 s windows. */
    ASR,

    /**
     * 4a: host-read ads and sponsor reads in the transcript (S3-01). It reads SYNC's or ASR's words. Runs right
     * after ASR, before the speaker and chapter stages (S2-12): the ad skipper comes first, and the LLM-heavy
     * stages after it may pause for a long time while the on-device model is busy.
     */
    ADS,

    /** 4b: landmarks of the spots ADS skips, for later episodes of any show (S3-01g). */
    PRINTS,

    /**
     * 4c: who hosts this episode and who is a guest (S3-03b): the feed's people checked against the episode's own
     * words, by the LLM where there is one. Shows with rotating hosts list them all at show level.
     */
    CAST,

    /** 5: word timestamps. */
    ALIGN,

    /** 6: speaker turns + voice embeddings. */
    DIARIZE,

    /** 7: words × turns → utterances. */
    MERGE,

    /** 7a: who each speaker is: publisher labels, introductions, the show's voice book, the cast (S3-03c). */
    NAMES,

    /** 7b: loudness per speaker for playback alignment (S3-05), from the audio and the transcript's speakers. */
    LOUDNESS,

    /** 8: chunk embeddings. */
    EMBED,

    /** 9: AI chapters. */
    CHAPTERS,

    /** 10: chapter titles, summaries, TL;DR. */
    SUMMARIES,
    ;

    val number: Int get() = ordinal

    val key: String get() = name.lowercase()
}

/** Where stages write the SEM. sema-data's `SemStore` implements it; each save also stores its [StageRecord]. */
@Suppress("TooManyFunctions") // one save per SEM part
interface SemRepository {
    suspend fun stages(episodeId: Long): Map<String, StageRecord>

    suspend fun load(episodeId: Long): SemanticEpisodeModel

    /** Records a stage that ran but produced nothing to store in a SEM table (e.g. DECODE, or a skip). */
    suspend fun saveStage(episodeId: Long, stage: StageRecord)

    /**
     * Intermediate stage output that later stages read but the SEM doesn't model (VAD regions, language
     * windows): text under [key], stored with the stage record in one transaction.
     */
    suspend fun saveArtifact(episodeId: Long, key: String, payload: String, stage: StageRecord)

    suspend fun artifact(episodeId: Long, key: String): String?

    suspend fun saveWords(episodeId: Long, words: List<SemWord>, stage: StageRecord)

    suspend fun saveUtterances(episodeId: Long, utterances: List<Utterance>, stage: StageRecord)

    /**
     * The merge stage's three outputs in one transaction: a stage record must never exist without all of its
     * output, or a resumed run would skip a half-written stage.
     */
    suspend fun saveMerged(
        episodeId: Long,
        words: List<SemWord>,
        utterances: List<Utterance>,
        speakers: List<SemSpeaker>,
        stage: StageRecord,
    )

    suspend fun saveSpeakers(episodeId: Long, speakers: List<SemSpeaker>, stage: StageRecord)

    suspend fun saveChapters(episodeId: Long, source: ChapterSource, chapters: List<Chapter>, stage: StageRecord?)

    /** Replaces the episode's ads except [AdType.DAI] ones, which belong to SYNC ([saveSynced]). */
    suspend fun saveAds(episodeId: Long, ads: List<AdSegment>, stage: StageRecord)

    /**
     * SYNC's outputs in one transaction: the publisher words moved to file time, the inserted ads found (replacing
     * only earlier [AdType.DAI] rows, so other ad detectors' results stay), and the sync map as an artifact.
     */
    suspend fun saveSynced(
        episodeId: Long,
        words: List<SemWord>,
        daiAds: List<AdSegment>,
        artifactKey: String,
        payload: String,
        stage: StageRecord,
    )

    suspend fun saveEntities(episodeId: Long, entities: List<SemEntity>, stage: StageRecord)

    suspend fun saveSummary(episodeId: Long, summary: EpisodeSummary, stage: StageRecord)

    /** S2-08's output in one transaction: titled AI chapters (null = leave chapters alone) and the summary. */
    suspend fun saveSummaries(episodeId: Long, aiChapters: List<Chapter>?, summary: EpisodeSummary, stage: StageRecord)

    suspend fun saveEmbeddings(
        episodeId: Long,
        kind: EmbeddingKind,
        embeddings: List<ChunkEmbedding>,
        stage: StageRecord,
    )
}

/**
 * Per-chunk checkpoints inside a long stage (PLAN S2-02): a stage that works through the audio in chunks saves
 * each finished chunk's output here (one atomic write per chunk). After a kill, the stage skips the chunks found
 * and only redoes the one that was in flight. Payloads are stage-defined text (JSON).
 */
interface ChunkStore {
    suspend fun chunks(episodeId: Long, stage: StageId): Map<Int, String>

    suspend fun put(episodeId: Long, stage: StageId, idx: Int, payload: String)

    suspend fun clear(episodeId: Long, stage: StageId)
}

/** Asked between stages and chunks. Non-null = stop now and resume later (thermal, lost charger, user pause). */
fun interface RunGuard {
    suspend fun pauseReason(): String?

    /** Like [pauseReason], before work that takes about [workMs] and can't be interrupted. */
    suspend fun pauseReasonBefore(workMs: Long): String? = pauseReason()

    companion object {
        /** The run's time is up; the next one goes on at once. */
        const val TIME_SLICE = "time slice"
    }
}

/** Thrown by [StageContext.checkpoint] to unwind a stage when the [RunGuard] says pause; finished chunks stay. */
class PipelinePaused(val reason: String) : Exception("paused: $reason")

data class PipelineProgress(
    val episodeId: Long,
    /** The first of the running stages, in [StageId]'s order. */
    val stage: StageId,
    /** 0..1 within [stage]. */
    val stageFraction: Float,
    /** 0..1 over the whole run, each stage weighted by [StageWeights] (S5-62). */
    val overall: Float,
)

sealed interface PipelineOutcome {
    data class Done(val ran: List<StageId>, val skipped: List<StageId>) : PipelineOutcome

    data class Paused(val at: StageId, val reason: String) : PipelineOutcome
}

/**
 * One analysis step. [inputHash] summarises everything the stage reads (upstream [StageRecord]s via
 * [StageContext.upstreamHash], audio identity, settings that change the output). The runner skips the stage when
 * the stored record has the same [version] and input hash. [run] must store its output *and* its record through
 * [StageContext.sem] (the `save…` calls do both in one transaction).
 */
interface PipelineStage {
    val id: StageId
    val version: Int

    suspend fun inputHash(ctx: StageContext): String

    suspend fun run(ctx: StageContext, inputHash: String)

    /**
     * S5-60: whether [stored], from another version or another input hash, is still this stage's result. A stage
     * that changed how it hashes or what it does may say so for results that would come out the same; their record
     * stays, and so do the hashes of the stages after it, which would all run again otherwise.
     */
    suspend fun keeps(ctx: StageContext, stored: StageRecord): Boolean = false
}
