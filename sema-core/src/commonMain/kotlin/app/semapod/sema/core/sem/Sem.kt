/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sem

import app.semapod.sema.core.publisher.Chapter

/*
 * The Semantic Episode Model (PLAN S2 "SEM data model"). Each pipeline stage writes its own part, with a
 * [StageRecord], so one stage can be re-run when its model improves without touching the others.
 * Times are milliseconds from the start of the episode audio.
 */

/**
 * One recognised word. [speakerId] is filled by the merge stage; [lang] is a BCP-47 tag from LangID.
 * [sourceSpeaker] is the speaker name the publisher's transcript gave, kept as is so the merge stage can name
 * diarized speakers again whenever it re-runs.
 */
data class SemWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val conf: Float,
    val speakerId: String? = null,
    val lang: String? = null,
    val sourceSpeaker: String? = null,
)

/** A speaker turn with its text; [firstWord]..[lastWord] index the episode's word list (inclusive). */
data class Utterance(
    val speakerId: String,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val firstWord: Int,
    val lastWord: Int,
)

/** Per-speaker loudness (ITU-R BS.1770-4) measured over that speaker's diarized segments, for S3-05. */
data class LoudnessStats(val integratedLufs: Double?, val loudnessRangeLu: Double?, val truePeakDbtp: Double?)

data class SemSpeaker(
    val id: String,
    val embedding: Vector?,
    val label: String? = null,
    val personId: Long? = null,
    val talkTimeMs: Long = 0,
    val loudness: LoudnessStats? = null,
)

enum class AdType { PREROLL, MIDROLL, POSTROLL, HOST_READ, DAI }

/** [signals] names the detectors that fired (e.g. "llm", "music_bed", "position"), for debugging and UI. */
data class AdSegment(
    val startMs: Long,
    val endMs: Long,
    val type: AdType,
    val sponsor: String?,
    val confidence: Float,
    val signals: Set<String> = emptySet(),
)

enum class EntityType { PERSON, ORGANIZATION, PLACE, WORK, PRODUCT, TOPIC, OTHER }

data class Mention(val startMs: Long, val endMs: Long)

data class SemEntity(
    val type: EntityType,
    val name: String,
    val mentions: List<Mention>,
    val wikidataId: String? = null,
)

/**
 * Episode-level text from S2-08: three-bullet TL;DR, an optional paragraph, key topics, key [quotes], and
 * [chapterNotes]: AI summaries of the *publisher's* chapters (keyed by start time), which can't be stored as SEM
 * chapters because the publisher's own rows stay the source of their placement and titles.
 */
data class EpisodeSummary(
    val tldr: List<String>,
    val summary: String?,
    val keyTopics: List<String>,
    val lang: String?,
    val quotes: List<KeyQuote> = emptyList(),
    val chapterNotes: List<ChapterNote> = emptyList(),
)

/** A verbatim utterance picked as quotable; times and speaker come from the utterance, never from the LLM. */
data class KeyQuote(val startMs: Long, val endMs: Long, val speakerId: String, val text: String)

/** AI summary of a publisher chapter starting at [startMs]. */
data class ChapterNote(val startMs: Long, val summary: String)

/** What a vector embeds: a transcript chunk (chaptering, search) or a whole chapter (library search, topic map). */
enum class EmbeddingKind { CHUNK, CHAPTER }

data class ChunkEmbedding(
    val kind: EmbeddingKind,
    val idx: Int,
    val startMs: Long,
    val endMs: Long,
    val vector: Vector,
)

/**
 * Provenance of one stage's output. [inputHash] identifies what the stage read (e.g. the transcript it chaptered),
 * so a stage is re-run when its input or [modelId]/[stageVersion] changes and skipped otherwise.
 */
data class StageRecord(
    val stage: String,
    val modelId: String,
    val stageVersion: Int,
    val inputHash: String,
    val completedAtMs: Long,
)

/** The whole SEM of one episode as read back from storage. Missing stages are empty, not errors. */
data class SemanticEpisodeModel(
    val episodeId: Long,
    val words: List<SemWord> = emptyList(),
    val utterances: List<Utterance> = emptyList(),
    val speakers: List<SemSpeaker> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val ads: List<AdSegment> = emptyList(),
    val entities: List<SemEntity> = emptyList(),
    val summary: EpisodeSummary? = null,
    val embeddings: List<ChunkEmbedding> = emptyList(),
    val stages: Map<String, StageRecord> = emptyMap(),
)
