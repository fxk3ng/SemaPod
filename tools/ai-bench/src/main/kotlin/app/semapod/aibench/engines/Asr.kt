/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.engines

import app.semapod.aibench.audio.PcmAudio

/** What kind of word timing an engine delivered. Decides whether S2-04 needs a separate alignment step. */
enum class Timing { NONE, START_ONLY, START_END }

data class TimedToken(val text: String, val startMs: Long, val endMs: Long?)

data class AsrOutput(val text: String, val tokens: List<TimedToken>, val timing: Timing, val notes: String? = null)

/**
 * Bench-local ASR contract. Deliberately not ai-api's AsrEngine (S0-04): the bench must measure
 * the raw engines, and its results decide what that interface needs.
 */
interface BenchAsr : AutoCloseable {
    val id: String

    /** One-time model load; measured separately from transcription. */
    suspend fun load() {}

    suspend fun transcribe(audio: PcmAudio, lang: String): AsrOutput

    override fun close() {}
}

/**
 * Thrown when an engine can't run here (no AICore, missing model files, unsupported locale, ...).
 * Recorded as "unavailable", not as a failure.
 */
class EngineUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Deterministic fake: returns the reference with every 10th word dropped → WER = floor(N/10)/N. */
class FakeAsr(private val referenceFor: (PcmAudio) -> String) : BenchAsr {
    override val id = "fake-asr"

    override suspend fun transcribe(audio: PcmAudio, lang: String): AsrOutput {
        val words = referenceFor(audio).split(' ').filter { it.isNotBlank() }
        val kept = words.filterIndexed { i, _ -> (i + 1) % DROP_EVERY != 0 }
        val stepMs = (audio.durationS * MS / words.size.coerceAtLeast(1)).toLong()
        val tokens = kept.mapIndexed { i, w -> TimedToken(w, i * stepMs, (i + 1) * stepMs) }
        return AsrOutput(kept.joinToString(" "), tokens, Timing.START_END, "fake")
    }

    private companion object {
        const val DROP_EVERY = 10
        const val MS = 1000.0
    }
}
