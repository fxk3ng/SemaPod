/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.Utterance

/**
 * What the transcript shows while an analysis runs (PLAN S2-11), before MERGE writes utterances. The lines have
 * no speakers ([SpeakerMerge.UNKNOWN]); they are split at pauses and the 30 s cap, like the final utterances.
 */
object PreliminaryTranscript {
    /**
     * From the ASR stage's checkpoints (window index → payload) while it runs. Windows are merged as ASR merges them
     * at the end (boundary repeats dropped). A payload that doesn't decode is skipped, not fatal.
     */
    fun fromAsrChunks(chunks: Map<Int, String>): List<Utterance> {
        val windows = chunks.entries.sortedBy {
            it.key
        }.mapNotNull { runCatching { WordCodec.decode(it.value) }.getOrNull() }
        return fromWords(AsrWindows.merge(windows).map { SemWord(it.text, it.startMs, it.endMs, it.conf) })
    }

    /** From ASR/ALIGN words (between the end of ASR and MERGE). */
    fun fromWords(words: List<SemWord>): List<Utterance> =
        SpeakerMerge.utterances(words.map { it.copy(speakerId = null) })
}
