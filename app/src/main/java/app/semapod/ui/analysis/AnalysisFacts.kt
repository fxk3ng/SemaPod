/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.analysis

import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.TranscriptSource
import app.semapod.sema.data.sem.AnalysisRow

/** How a stage went, read from the model id it recorded (SourceStage, SyncStage, AdStage provenance). */
sealed interface StepFact {
    /** The stage hasn't run for this episode. */
    data object NotYet : StepFact

    /**
     * It ran with [model] and found [count] items; [failedWindows] answered unusably (ADS). [early]: only the likely
     * ad breaks so far, transcribed before the rest of the episode (S5-77).
     */
    data class Done(val model: String, val count: Int, val failedWindows: Int = 0, val early: Boolean = false) :
        StepFact

    /** It recorded "skip:<why>". */
    data class Skipped(val why: String) : StepFact

    /** ADS without the model ("cues:<why>"): [count] reads from cue words alone. */
    data class CuesOnly(val why: String, val count: Int) : StepFact
}

/** Where the episode's transcript comes from: the publisher, the phone (S2-04: done or still to do), or nowhere. */
enum class TranscriptFact { NOT_YET, PUBLISHER, ON_DEVICE, TRANSCRIBING, NONE }

/** What the analysis page says about one episode. */
data class AnalysisFacts(val transcript: TranscriptFact, val sync: StepFact, val ads: StepFact) {
    companion object {
        fun of(row: AnalysisRow): AnalysisFacts {
            val models = row.stageModels
            val source = models[StageId.SOURCE.key]
            val asr = models[StageId.ASR.key]
            val transcript = when {
                source == null -> TranscriptFact.NOT_YET

                source.startsWith("publisher:") -> TranscriptFact.PUBLISHER

                source != TranscriptSource.ASR.modelId -> TranscriptFact.NONE

                asr == null -> TranscriptFact.TRANSCRIBING

                asr.startsWith(SKIP) -> TranscriptFact.NONE

                // no recognizer for the language
                else -> TranscriptFact.ON_DEVICE
            }
            return AnalysisFacts(
                transcript = transcript,
                sync = step(models[StageId.SYNC.key], row.insertedAds),
                ads = step(models[StageId.ADS.key], row.adReads),
            )
        }

        private fun step(modelId: String?, count: Int): StepFact = when {
            modelId == null -> StepFact.NotYet

            modelId.startsWith(SKIP) -> StepFact.Skipped(modelId.removePrefix(SKIP))

            modelId.startsWith(CUES) -> StepFact.CuesOnly(modelId.removePrefix(CUES), count)

            modelId == "cues" -> StepFact.CuesOnly("", count)

            else -> {
                val failed = FAILED.find(modelId)
                StepFact.Done(
                    model = modelName(modelId.replace(FAILED, "").trim().removePrefix(EARLY)),
                    count = count,
                    failedWindows = failed?.groupValues?.get(1)?.toInt() ?: 0,
                    early = modelId.startsWith(EARLY),
                )
            }
        }

        /** "gemini-nano-mlkit+cache" → "Gemini Nano + cache"; unknown ids stay as they are. */
        fun modelName(modelId: String): String = modelId.split('+').joinToString(" + ") { NAMES[it] ?: it }

        private const val SKIP = "skip:"
        private const val CUES = "cues:"
        private const val EARLY = "early:"
        private val FAILED = Regex("""\((\d+) failed\)""")
        private val NAMES = mapOf(
            "gemini-nano-mlkit" to "Gemini Nano",
            "mlkit-speech-basic" to "ML Kit speech",
            "mlkit-speech-advanced" to "ML Kit speech",
            "cache" to "cache",
            TranscriptSource.ASR.modelId to "speech recognition",
        )
    }
}
