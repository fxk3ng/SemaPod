/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.publisher.PublisherTranscript
import app.semapod.sema.core.publisher.WordTiming
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord

/** Where the episode's words come from (PLAN S2-03). */
enum class TranscriptSource(val modelId: String) {
    /** Publisher transcript with per-word times: no ASR, no alignment. */
    PUBLISHER_EXACT("publisher:exact"),

    /** Publisher transcript with cue/paragraph times only: no ASR, but ALIGN refines word times. */
    PUBLISHER_COARSE("publisher:coarse"),

    /** No usable publisher transcript: run ASR. */
    ASR("asr"),
    ;

    val needsAsr: Boolean get() = this == ASR
    val needsAlignment: Boolean get() = this != PUBLISHER_EXACT

    companion object {
        fun ofModelId(id: String?): TranscriptSource? = entries.firstOrNull { it.modelId == id }
    }
}

/** What stage 0 needs to know about an episode. [durationMs] null = unknown (coverage isn't checked then). */
data class SourceInput(
    val transcript: PublisherTranscript?,
    val durationMs: Long?,
    /**
     * The length the feed declares: the publisher's version, without dynamically inserted ads (SYNC, S2-03b).
     * [durationMs] may come from the downloaded file instead.
     */
    val publisherDurationMs: Long? = null,
    /** The feed's language (BCP 47), when it declares one. */
    val language: String? = null,
)

/** The publisher transcript of an episode, if any (Android: S1-07's importer + `publisher_transcript_segment`). */
fun interface PublisherTranscriptSource {
    suspend fun load(episodeId: Long): SourceInput
}

/**
 * Stage 0, source check (PLAN S2-03, ADR-012). A publisher transcript replaces ASR, the most expensive stage, when
 * it covers at least [MIN_COVERAGE] of the episode; one that stops early (a teaser, a truncated file) does not.
 * Publisher words go into the SEM here, with the publisher's speaker labels; diarization still runs later
 * (voiceprints, per-speaker loudness), and alignment runs when the timing is coarse.
 */
class SourceStage(private val publisher: PublisherTranscriptSource) : PipelineStage {
    override val id = StageId.SOURCE
    override val version = 2 // 2: speaker labels moved out of the text

    /**
     * S5-60: the length counts only through the decision it takes part in. It used to count itself, and the player's
     * more exact length, stored on the first play, made every stage after this one run again.
     */
    override suspend fun inputHash(ctx: StageContext): String {
        val input = publisher.load(ctx.episodeId)
        return ctx.upstreamHash(extra = "source=${decide(input).modelId};${fingerprint(input)}")
    }

    /** A result hashed the old way, with either length, stays while the decision is the same. */
    override suspend fun keeps(ctx: StageContext, stored: StageRecord): Boolean {
        if (stored.stageVersion != version) return false
        val input = publisher.load(ctx.episodeId)
        val old = listOf(input.durationMs, input.publisherDurationMs).map {
            ctx.upstreamHash(extra = "dur=$it;${fingerprint(input)}")
        }
        return stored.inputHash in old && stored.modelId == decide(input).modelId
    }

    private fun fingerprint(input: SourceInput): String {
        val t = input.transcript ?: return "none"
        // The language only where it goes into the words (S5-12), so ASR episodes keep their hashes.
        return "${t.timing}:${t.words.size}:${t.segments.lastOrNull()?.endMs}:lang=${feedLanguage(input)}:" +
            Hashing.fnv1a64Hex(t.segments.joinToString("\n") { "${it.startMs} ${it.speaker} ${it.text}" })
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val input = publisher.load(ctx.episodeId)
        val source = decide(input)
        val record = ctx.stageRecord(source.modelId, version, inputHash)
        val transcript = input.transcript
        if (source.needsAsr || transcript == null) {
            ctx.sem.saveStage(ctx.episodeId, record)
        } else {
            ctx.sem.saveWords(ctx.episodeId, words(transcript, feedLanguage(input)), record)
        }
    }

    companion object {
        /** Share of the episode the transcript must reach to be trusted instead of ASR. */
        const val MIN_COVERAGE = 0.5

        fun decide(input: SourceInput): TranscriptSource {
            val t = input.transcript?.takeIf { it.words.isNotEmpty() } ?: return TranscriptSource.ASR
            val end = t.words.maxOf { it.endMs }
            val covered = input.durationMs?.let { it <= 0 || end >= it * MIN_COVERAGE } ?: true
            return when {
                !covered -> TranscriptSource.ASR
                t.timing == WordTiming.EXACT -> TranscriptSource.PUBLISHER_EXACT
                else -> TranscriptSource.PUBLISHER_COARSE
            }
        }

        /**
         * The feed's language, normalised. A publisher transcript has no language of its own; without it the
         * LLM stages took a German episode for English (S5-12: English prompts, unusable answers, no titles).
         */
        fun feedLanguage(input: SourceInput): String? =
            input.language?.let { runCatching { LanguageTag.of(it).value }.getOrNull() }

        /** Publisher words with the speaker label of the segment each word starts in, in [lang]. */
        fun words(t: PublisherTranscript, lang: String?): List<SemWord> {
            var seg = 0
            return t.words.sortedBy { it.startMs }.map { w ->
                while (seg < t.segments.lastIndex && w.startMs >= t.segments[seg + 1].startMs) seg++
                val speaker = t.segments.getOrNull(seg)?.takeIf { w.startMs >= it.startMs }?.speaker
                SemWord(
                    w.text,
                    w.startMs,
                    w.endMs,
                    w.conf,
                    speakerId = speaker?.let {
                        "pub:$it"
                    },
                    sourceSpeaker = speaker,
                    lang = lang,
                )
            }
        }
    }
}

/** The SOURCE decision for later stages; null when stage 0 hasn't run (or isn't registered). */
fun StageContext.transcriptSource(): TranscriptSource? = TranscriptSource.ofModelId(record(StageId.SOURCE)?.modelId)

/** Records that a stage had nothing to do (e.g. ASR with a publisher transcript); downstream still sees a record. */
suspend fun StageContext.skip(version: Int, inputHash: String, why: String) =
    sem.saveStage(episodeId, stageRecord("skip:$why", version, inputHash))
