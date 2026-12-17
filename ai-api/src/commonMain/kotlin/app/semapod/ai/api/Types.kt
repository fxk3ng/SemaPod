/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.api

import kotlin.jvm.JvmInline

/** BCP-47 language tag, normalised: language lowercase, region uppercase, "_" → "-" (e.g. "pt_br" → "pt-BR"). */
@JvmInline
value class LanguageTag private constructor(val value: String) {
    /** Primary language subtag, e.g. "pt" for "pt-BR". Providers usually decide support on this. */
    val language: String get() = value.substringBefore('-')

    override fun toString(): String = value

    companion object {
        private const val REGION_LENGTH = 2

        fun of(raw: String): LanguageTag {
            val parts = raw.trim().replace('_', '-').split('-').filter { it.isNotEmpty() }
            require(parts.isNotEmpty()) { "empty language tag" }
            val normalised = parts.mapIndexed { i, p ->
                when {
                    i == 0 -> p.lowercase()
                    p.length == REGION_LENGTH -> p.uppercase()
                    else -> p
                }
            }
            return LanguageTag(normalised.joinToString("-"))
        }
    }
}

/** How well a provider handles a request. The router prefers FULL over DEGRADED across all tiers. */
enum class Support { FULL, DEGRADED, NONE }

/** Half-open interval [startMs, endMs) on the episode timeline. */
data class TimeRange(val startMs: Long, val endMs: Long) {
    init {
        require(startMs in 0..endMs) { "invalid range [$startMs, $endMs)" }
    }

    val durationMs: Long get() = endMs - startMs

    fun overlaps(other: TimeRange): Boolean = startMs < other.endMs && other.startMs < endMs
}

/**
 * Decoded episode audio: mono float PCM in [-1, 1). Random access so stages can be re-run on any window
 * and transcription can resume after a provider fallback.
 */
interface PcmSource {
    val sampleRate: Int
    val durationMs: Long

    /** Samples for [range], clamped to the source. */
    suspend fun read(range: TimeRange): FloatArray
}

enum class RegionKind { SPEECH, MUSIC, SILENCE }

/**
 * One [AudioTagger] frame from [startMs]: probabilities 0…1 that it holds speech, and music (any music class:
 * music, background or theme music, jingle). Not exclusive: a read over a music bed has both.
 */
data class AudioFrame(val startMs: Long, val speech: Float, val music: Float)

data class AudioRegion(val range: TimeRange, val kind: RegionKind)

/**
 * One recognised word with its time span. Engines that only report start times (ML Kit word timing,
 * Whisper token timestamps; see ADR-002) must fill [endMs] from the next word's start or run an [Aligner].
 */
data class Word(val text: String, val startMs: Long, val endMs: Long, val conf: Float) {
    init {
        require(startMs in 0..endMs) { "invalid word span [$startMs, $endMs)" }
        require(conf in 0f..1f) { "confidence out of range: $conf" }
    }
}

/**
 * A streamed piece of transcript. Non-final segments are provisional: after a provider fallback the
 * replacement engine may re-emit that stretch of audio, so consumers only persist [isFinal] segments.
 */
data class AsrSegment(val words: List<Word>, val lang: LanguageTag, val isFinal: Boolean) {
    val text: String get() = words.joinToString(" ") { it.text }
    val startMs: Long? get() = words.firstOrNull()?.startMs
    val endMs: Long? get() = words.lastOrNull()?.endMs
}

data class AsrOptions(
    /** Null = unknown; the engine (or a LangId pass) decides. */
    val language: LanguageTag? = null,
    val wordTimestamps: Boolean = true,
    /** Skip audio before this point: used to resume after an interruption or a provider fallback. */
    val resumeFromMs: Long = 0,
    /** Throughput or accuracy, where the engine has the choice (S2-04i). */
    val quality: AsrQuality = AsrQuality.BEST,
)

/**
 * S2-04i: FAST favours throughput (e.g. ML Kit fed faster than its accurate pace), BEST favours accuracy. FASTEST
 * (S5-45) is the highest pace that still gives a usable transcript.
 */
enum class AsrQuality { BEST, FAST, FASTEST }

@JvmInline
value class SpeakerId(val value: String)

data class SpeakerTurn(val range: TimeRange, val speaker: SpeakerId, val conf: Float = 1f)

data class DiarizationOptions(
    /**
     * Speaker count when known (e.g. from Podcasting 2.0 <podcast:person> tags). Bench result (ADR-002):
     * a known count reaches the oracle DER, so pass it whenever the feed provides it.
     */
    val expectedSpeakers: Int? = null,
    /** How far the segmentation model's window moves on; smaller steps hear every second more often (S5-45). */
    val stepMs: Long = 1_000,
    val threads: Int = 2,
    /** Where a long diarization keeps what it has finished. */
    val pieces: DiarizerPieces = DiarizerPieces.NONE,
)

/**
 * S5-42: finished pieces of one episode, so an interrupted diarization goes on where it stopped. A piece is the
 * diarizer's own format and holds voices: whoever keeps it keeps it encrypted.
 */
interface DiarizerPieces {
    suspend fun load(key: String): ByteArray?

    suspend fun save(key: String, piece: ByteArray)

    /** Before each piece, with [done] of [count] finished. May throw to stop here. */
    suspend fun next(done: Int, count: Int)

    companion object {
        val NONE = object : DiarizerPieces {
            override suspend fun load(key: String): ByteArray? = null

            override suspend fun save(key: String, piece: ByteArray) = Unit

            override suspend fun next(done: Int, count: Int) = Unit
        }
    }
}

data class DiarizationResult(val turns: List<SpeakerTurn>, val embeddings: Map<SpeakerId, FloatArray>)

data class LlmRequest(
    val prompt: String,
    val system: String? = null,
    val maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS,
    val temperature: Float = DEFAULT_TEMPERATURE,
    /** JSON schema the answer must follow; engines use constrained decoding where they can. */
    val jsonSchema: String? = null,
    /** Language of the content (not of the instructions). Used for routing. */
    val language: LanguageTag? = null,
) {
    companion object {
        /** Gemini Nano guidance: keep outputs short (PLAN §2). */
        const val DEFAULT_MAX_OUTPUT_TOKENS = 256
        const val DEFAULT_TEMPERATURE = 0.2f
    }
}

enum class FinishReason { STOP, MAX_TOKENS, FILTERED }

data class LlmResult(
    val text: String,
    val finishReason: FinishReason,
    val providerId: String,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
)
