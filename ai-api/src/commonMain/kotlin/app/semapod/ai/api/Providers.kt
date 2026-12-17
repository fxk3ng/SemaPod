/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.api

import kotlinx.coroutines.flow.Flow

/**
 * Where a provider runs. The order of the entries is the router's priority (CLAUDE.md rule 2):
 * OS AI first, then a bundled model on NPU/GPU, then a bundled model on CPU.
 */
enum class ProviderTier { OS, BUNDLED_ACCELERATED, BUNDLED_CPU }

/**
 * Common part of every AI provider. Calls may throw [AiUnavailableException]; the router treats that as
 * "try the next provider". Any other exception is a bug and propagates.
 */
interface AiProvider {
    /** Stable id, e.g. "mlkit-speech-basic", "whisper-base-cpu". Used for cool-downs, logs and SEM provenance. */
    val id: String
    val tier: ProviderTier

    /** Cheap check, called before every routing decision. Null = language unknown / not applicable. */
    suspend fun supports(lang: LanguageTag?): Support
}

interface AsrEngine : AiProvider {
    /** Streaming and resumable (see [AsrOptions.resumeFromMs]). Cold flow: nothing runs until collected. */
    fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment>
}

/** Forced alignment: exact word spans for text from ASR or a publisher transcript. */
interface Aligner : AiProvider {
    suspend fun align(audio: PcmSource, text: List<AsrSegment>): List<Word>
}

interface Vad : AiProvider {
    fun regions(audio: PcmSource): Flow<AudioRegion>
}

/**
 * Sound classes over a whole source (S3-01f, ADR-019): speech and music probabilities per frame, for the acoustic
 * ad pass. Frames start every [hopMs]; each covers [frameMs] of audio.
 */
interface AudioTagger : AiProvider {
    val hopMs: Long
    val frameMs: Long

    /** Runs over all of [audio]; [onProgress] gets 0…1. Cancellable between frames. */
    suspend fun tag(audio: PcmSource, onProgress: (Float) -> Unit = {}): List<AudioFrame>
}

/**
 * Speech enhancement on the audio path (S3-06a, ADR-020): denoises one mono stream as it plays. Not a coroutine
 * API: streams are driven sample by sample from an audio worker thread.
 */
interface SpeechEnhancer : AiProvider {
    /**
     * A stream at [sampleRate] Hz; at most [attenuationLimitDb] of noise is removed (≥ 100 = no limit).
     * Throws [AiUnavailableException] when the model can't run here.
     */
    fun open(sampleRate: Int, attenuationLimitDb: Float): EnhancerStream
}

/** One mono stream of a [SpeechEnhancer]. Used from one thread at a time; [close] frees native memory. */
interface EnhancerStream : AutoCloseable {
    /** Output lags input by this many samples, constant for the stream's life. */
    val latencyFrames: Int

    /** Enhances `input[0 until n]` into `output[0 until n]`. */
    fun process(input: FloatArray, output: FloatArray, n: Int)

    /** Forgets all audio, e.g. after a seek; the next output again lags by [latencyFrames]. */
    fun reset()
}

interface LangId : AiProvider {
    suspend fun detect(audio: PcmSource, window: TimeRange): LanguageTag
}

interface Diarizer : AiProvider {
    suspend fun diarize(
        audio: PcmSource,
        speech: List<AudioRegion>,
        opts: DiarizationOptions = DiarizationOptions(),
    ): DiarizationResult
}

interface LlmEngine : AiProvider {
    /** Input budget. Callers chunk (map-reduce) to stay under it; Gemini Nano is ~4k (PLAN §2). */
    val maxInputTokens: Int

    suspend fun countTokens(text: String): Int

    /** Prefers structured JSON output when [LlmRequest.jsonSchema] is set. */
    suspend fun generate(req: LlmRequest): LlmResult
}

interface Embedder : AiProvider {
    val dim: Int

    /** One L2-normalised vector of size [dim] per input text. */
    suspend fun embed(texts: List<String>): List<FloatArray>
}

enum class Accelerator { CPU, GPU, NPU }

/** Coarse thermal state, mirrors Android PowerManager.THERMAL_STATUS_* without depending on it. */
enum class ThermalState { NONE, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY, SHUTDOWN }

data class CapabilityReport(
    val deviceModel: String,
    val socModel: String,
    val totalRamMb: Long,
    val cpuCores: Int,
    val accelerators: Set<Accelerator>,
    val thermal: ThermalState,
    /** OS AI feature → availability, e.g. "gemini-nano-prompt" → DEGRADED when it still needs a download. */
    val osAi: Map<String, Support>,
)

interface DeviceCapabilities {
    suspend fun probe(): CapabilityReport
}
