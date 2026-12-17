/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.fake

import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.Aligner
import app.semapod.ai.api.AsrEngine
import app.semapod.ai.api.AsrOptions
import app.semapod.ai.api.AsrSegment
import app.semapod.ai.api.AudioFrame
import app.semapod.ai.api.AudioRegion
import app.semapod.ai.api.AudioTagger
import app.semapod.ai.api.DiarizationOptions
import app.semapod.ai.api.DiarizationResult
import app.semapod.ai.api.Diarizer
import app.semapod.ai.api.Embedder
import app.semapod.ai.api.FinishReason
import app.semapod.ai.api.LangId
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.LlmEngine
import app.semapod.ai.api.LlmRequest
import app.semapod.ai.api.LlmResult
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.RegionKind
import app.semapod.ai.api.SpeakerId
import app.semapod.ai.api.SpeakerTurn
import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Vad
import app.semapod.ai.api.Word
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlin.math.sqrt

/** Replays the fixture words in segments of [EpisodeFixture.segmentWords]; honours resumeFromMs. */
class FakeAsrEngine(
    private val fixture: EpisodeFixture,
    private val behavior: FakeBehavior = FakeBehavior("fake-asr", languages = setOf(fixture.lang.language)),
) : AsrEngine {
    override val id get() = behavior.id
    override val tier get() = behavior.tier

    override suspend fun supports(lang: LanguageTag?) = behavior.support(lang)

    override fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment> = flow {
        val words = fixture.words.filter { it.s >= opts.resumeFromMs }.map { it.toWord(opts.wordTimestamps) }
        words.chunked(fixture.segmentWords).forEachIndexed { i, chunk ->
            behavior.check(i)
            emit(AsrSegment(chunk, fixture.lang, isFinal = true))
        }
    }
}

/** Returns the input words unchanged, with end times filled from the next word where missing. */
class FakeAligner(private val behavior: FakeBehavior = FakeBehavior("fake-aligner")) : Aligner {
    private val calls = CallCounter()
    override val id get() = behavior.id
    override val tier get() = behavior.tier

    override suspend fun supports(lang: LanguageTag?) = behavior.support(lang)

    override suspend fun align(audio: PcmSource, text: List<AsrSegment>): List<Word> {
        behavior.check(calls.next())
        val words = text.flatMap { it.words }
        return words.mapIndexed { i, w ->
            if (w.endMs > w.startMs) w else w.copy(endMs = words.getOrNull(i + 1)?.startMs ?: (w.startMs + GAP_MS))
        }
    }

    private companion object {
        const val GAP_MS = 300L
    }
}

/**
 * Frames every [hopMs] from [classify] (start ms → speech, music); by default plain speech throughout. Deterministic,
 * for the acoustic pass's tests.
 */
class FakeAudioTagger(
    override val hopMs: Long = 480,
    override val frameMs: Long = 975,
    private val behavior: FakeBehavior = FakeBehavior("fake-tagger"),
    private val classify: (Long) -> Pair<Float, Float> = { 1f to 0f },
) : AudioTagger {
    override val id get() = behavior.id
    override val tier get() = behavior.tier

    override suspend fun supports(lang: LanguageTag?) = behavior.support(lang)

    override suspend fun tag(audio: PcmSource, onProgress: (Float) -> Unit): List<AudioFrame> {
        behavior.check(0)
        val starts = (0..audio.durationMs - frameMs step hopMs).toList()
        return starts.mapIndexed { i, t ->
            onProgress((i + 1f) / starts.size)
            val (speech, music) = classify(t)
            AudioFrame(t, speech, music)
        }
    }
}

/** Fixture regions, or one SPEECH region covering the whole episode. */
class FakeVad(private val fixture: EpisodeFixture, private val behavior: FakeBehavior = FakeBehavior("fake-vad")) :
    Vad {
    override val id get() = behavior.id
    override val tier get() = behavior.tier

    override suspend fun supports(lang: LanguageTag?) = behavior.support(lang)

    override fun regions(audio: PcmSource): Flow<AudioRegion> {
        behavior.check(0)
        val regions = fixture.regions.map {
            AudioRegion(TimeRange(it.s, it.e), RegionKind.valueOf(it.kind.uppercase()))
        }
            .ifEmpty { listOf(AudioRegion(TimeRange(0, fixture.durationMs), RegionKind.SPEECH)) }
        return regions.asFlow()
    }
}

class FakeLangId(
    private val fixture: EpisodeFixture,
    private val behavior: FakeBehavior = FakeBehavior("fake-langid"),
) : LangId {
    private val calls = CallCounter()
    override val id get() = behavior.id
    override val tier get() = behavior.tier

    override suspend fun supports(lang: LanguageTag?) = behavior.support(lang)

    override suspend fun detect(audio: PcmSource, window: TimeRange): LanguageTag {
        behavior.check(calls.next())
        return fixture.lang
    }
}

/** Fixture turns; one deterministic unit-length embedding per speaker. */
class FakeDiarizer(
    private val fixture: EpisodeFixture,
    private val behavior: FakeBehavior = FakeBehavior("fake-diarizer"),
) : Diarizer {
    private val calls = CallCounter()
    override val id get() = behavior.id
    override val tier get() = behavior.tier

    override suspend fun supports(lang: LanguageTag?) = behavior.support(lang)

    override suspend fun diarize(
        audio: PcmSource,
        speech: List<AudioRegion>,
        opts: DiarizationOptions,
    ): DiarizationResult {
        behavior.check(calls.next())
        val turns = fixture.turns.map { SpeakerTurn(TimeRange(it.s, it.e), SpeakerId(it.speaker)) }
        val embeddings = turns.map { it.speaker }.distinct().associateWith { HashEmbedding.of(it.value, EMBEDDING_DIM) }
        return DiarizationResult(turns, embeddings)
    }

    companion object {
        const val EMBEDDING_DIM = 192 // CAM++ size, so downstream code sees realistic shapes
    }
}

/**
 * Rule-based LLM: first [LlmRule] whose match occurs in the prompt, else [EpisodeFixture.llmDefault].
 * Token count ≈ chars / 4; prompts above [maxInputTokens] fail with INPUT_TOO_LONG like a real engine.
 */
class FakeLlmEngine(
    private val fixture: EpisodeFixture,
    override val maxInputTokens: Int = DEFAULT_MAX_INPUT_TOKENS,
    private val behavior: FakeBehavior = FakeBehavior("fake-llm"),
) : LlmEngine {
    private val calls = CallCounter()
    override val id get() = behavior.id
    override val tier get() = behavior.tier

    override suspend fun supports(lang: LanguageTag?) = behavior.support(lang)

    override suspend fun countTokens(text: String): Int = (text.length + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN

    override suspend fun generate(req: LlmRequest): LlmResult {
        behavior.check(calls.next())
        val input = countTokens(req.prompt) + countTokens(req.system.orEmpty())
        if (input > maxInputTokens) {
            throw AiUnavailableException(
                AiUnavailableException.Reason.INPUT_TOO_LONG,
                "$input > $maxInputTokens tokens",
            )
        }
        val text = fixture.llm.firstOrNull { req.prompt.contains(it.match) }?.response ?: fixture.llmDefault
        val output = countTokens(text)
        val finish = if (output > req.maxOutputTokens) FinishReason.MAX_TOKENS else FinishReason.STOP
        return LlmResult(text, finish, id, input, minOf(output, req.maxOutputTokens))
    }

    companion object {
        const val DEFAULT_MAX_INPUT_TOKENS = 4000 // Gemini Nano class (PLAN §2)
        private const val CHARS_PER_TOKEN = 4
    }
}

/** Character-trigram hashing embedder: deterministic, and texts sharing trigrams have positive cosine. */
class FakeEmbedder(
    override val dim: Int = DEFAULT_DIM,
    private val behavior: FakeBehavior = FakeBehavior("fake-embedder"),
) : Embedder {
    private val calls = CallCounter()
    override val id get() = behavior.id
    override val tier get() = behavior.tier

    override suspend fun supports(lang: LanguageTag?) = behavior.support(lang)

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        behavior.check(calls.next())
        return texts.map { HashEmbedding.trigrams(it, dim) }
    }

    companion object {
        const val DEFAULT_DIM = 64
    }
}

/** Deterministic, platform-independent hashing (FNV-1a), so fakes give identical vectors on JVM and iOS. */
internal object HashEmbedding {
    private const val FNV_OFFSET = 0x811C9DC5.toInt()
    private const val FNV_PRIME = 0x01000193
    private const val TRIGRAM = 3

    fun fnv1a(s: String): Int = s.fold(FNV_OFFSET) { h, c -> (h xor c.code) * FNV_PRIME }

    fun of(seed: String, dim: Int): FloatArray {
        val v = FloatArray(dim) { i -> ((fnv1a("$seed#$i") ushr 1) % RANGE).toFloat() / RANGE - 0.5f }
        return v.normalised()
    }

    fun trigrams(text: String, dim: Int): FloatArray {
        val v = FloatArray(dim)
        val t = " ${text.lowercase()} "
        for (i in 0..t.length - TRIGRAM) v[(fnv1a(t.substring(i, i + TRIGRAM)) ushr 1) % dim] += 1f
        return v.normalised()
    }

    private fun FloatArray.normalised(): FloatArray {
        val n = sqrt(sumOf { (it * it).toDouble() }).toFloat()
        return if (n == 0f) this else FloatArray(size) { this[it] / n }
    }

    private const val RANGE = 10_000
}

internal val EpisodeFixture.lang: LanguageTag get() = LanguageTag.of(language)

internal fun FixtureWord.toWord(withTimes: Boolean) = Word(w, if (withTimes) s else 0, if (withTimes) e else 0, c)
