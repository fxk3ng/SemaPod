/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.tuning

import app.semapod.ai.api.AsrQuality

/** How fast the recognizer hears the episode outside the likely ad breaks. */
enum class SpeechPace {
    BEST,

    /** Best while nobody waits for it and the phone charges, else fast. */
    AUTOMATIC,
    FAST,
    FASTEST,
    ;

    fun quality(unhurried: Boolean): AsrQuality = when (this) {
        BEST -> AsrQuality.BEST
        AUTOMATIC -> if (unhurried) AsrQuality.BEST else AsrQuality.FAST
        FAST -> AsrQuality.FAST
        FASTEST -> AsrQuality.FASTEST
    }
}

/** Where the language model looks for sponsor reads. */
enum class AdSearch {
    EVERYWHERE,

    /** Only where something points to an ad, the passages next to it, and the episode's start and end. */
    LIKELY,
}

/**
 * S5-45, ADR-028: what trades the quality of an analysis for its speed. The listener picks one of the [LEVELS] with a
 * slider, or sets each value on its own. The values say how a stage works, never when: the order of the stages is the
 * same for all ([app.semapod.sema.core.pipeline.PipelineRunner]).
 *
 * None of them is part of a stage's input hash: a finished analysis stays as it is, and a new setting applies to what
 * is analysed from then on.
 */
data class AnalysisTuning(
    val speech: SpeechPace,
    /** The likely ad breaks, which are recognised first so they can be skipped early. */
    val adBreaks: AsrQuality,
    /** The probes that put a publisher's transcript on the timeline of this copy of the file. */
    val matching: AsrQuality,
    val adSearch: AdSearch,
    /** The speaker model looks at 10 s at a time; this is how far it moves on. */
    val speakerStepMs: Long,
    val speakerThreads: Int,
    /** No speaker recognition where the publisher's transcript already names who speaks. */
    val trustNames: Boolean,
    /** The language model reads both sides of every chapter border and drops those inside a topic. */
    val checkChapters: Boolean,
) {
    /** For the preferences; [decode] reads it back, also from a version with other values. */
    fun encode(): String = listOf(
        "speech" to speech.name,
        "adBreaks" to adBreaks.name,
        "matching" to matching.name,
        "adSearch" to adSearch.name,
        "speakerStepMs" to speakerStepMs,
        "speakerThreads" to speakerThreads,
        "trustNames" to trustNames,
        "checkChapters" to checkChapters,
    ).joinToString(";") { (k, v) -> "$k=$v" }

    companion object {
        val SPEAKER_STEPS_MS = listOf(1_000L, 2_500L, 5_000L)
        val SPEAKER_THREADS = listOf(1, 2, 4)

        /** From best quality to fastest. */
        val LEVELS = listOf(
            AnalysisTuning(
                speech = SpeechPace.BEST,
                adBreaks = AsrQuality.BEST,
                matching = AsrQuality.BEST,
                adSearch = AdSearch.EVERYWHERE,
                speakerStepMs = 1_000,
                speakerThreads = 2,
                trustNames = false,
                checkChapters = true,
            ),
            AnalysisTuning(
                speech = SpeechPace.BEST,
                adBreaks = AsrQuality.FAST,
                matching = AsrQuality.BEST,
                adSearch = AdSearch.EVERYWHERE,
                speakerStepMs = 1_000,
                speakerThreads = 2,
                trustNames = false,
                checkChapters = true,
            ),
            AnalysisTuning(
                speech = SpeechPace.AUTOMATIC,
                adBreaks = AsrQuality.FAST,
                matching = AsrQuality.BEST,
                adSearch = AdSearch.EVERYWHERE,
                speakerStepMs = 1_000,
                speakerThreads = 2,
                trustNames = true,
                checkChapters = true,
            ),
            AnalysisTuning(
                speech = SpeechPace.FAST,
                adBreaks = AsrQuality.FAST,
                matching = AsrQuality.FAST,
                adSearch = AdSearch.LIKELY,
                speakerStepMs = 2_500,
                speakerThreads = 2,
                trustNames = true,
                checkChapters = true,
            ),
            AnalysisTuning(
                speech = SpeechPace.FASTEST,
                adBreaks = AsrQuality.FASTEST,
                matching = AsrQuality.FAST,
                adSearch = AdSearch.LIKELY,
                speakerStepMs = 5_000,
                speakerThreads = 2,
                trustNames = true,
                checkChapters = false,
            ),
        )
        const val BALANCED_LEVEL = 2
        val BALANCED = LEVELS[BALANCED_LEVEL]

        fun decode(text: String): AnalysisTuning {
            val values = text.split(';').mapNotNull { p ->
                p.split('=').takeIf { it.size == 2 }?.let { (k, v) -> k to v }
            }.toMap()
            fun <E : Enum<E>> pick(key: String, all: List<E>, otherwise: E) =
                all.firstOrNull { it.name == values[key] } ?: otherwise
            val b = BALANCED
            return AnalysisTuning(
                speech = pick("speech", SpeechPace.entries, b.speech),
                adBreaks = pick("adBreaks", AsrQuality.entries, b.adBreaks),
                matching = pick("matching", AsrQuality.entries, b.matching),
                adSearch = pick("adSearch", AdSearch.entries, b.adSearch),
                speakerStepMs = values["speakerStepMs"]?.toLongOrNull()?.takeIf { it in SPEAKER_STEPS_MS }
                    ?: b.speakerStepMs,
                speakerThreads = values["speakerThreads"]?.toIntOrNull()?.takeIf { it in SPEAKER_THREADS }
                    ?: b.speakerThreads,
                trustNames = values["trustNames"]?.toBooleanStrictOrNull() ?: b.trustNames,
                checkChapters = values["checkChapters"]?.toBooleanStrictOrNull() ?: b.checkChapters,
            )
        }
    }
}
