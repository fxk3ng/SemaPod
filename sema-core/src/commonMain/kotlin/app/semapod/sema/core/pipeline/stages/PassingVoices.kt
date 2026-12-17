/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.DiarizationResult
import app.semapod.ai.api.SpeakerId

/**
 * S5-59: a report quotes a dozen people for a few seconds each. The diarizer tells them apart, rightly, but twelve
 * numbered speakers help nobody, and so little speech makes no voice to recognise again. Who speaks for less than
 * [MIN_MS] in all, and less than a [SHARE]th of the talk, is nobody in particular ([SpeakerMerge.UNKNOWN]); the others
 * are numbered without gaps.
 */
internal object PassingVoices {
    const val MIN_MS = 15_000L
    const val SHARE = 20

    fun removed(result: DiarizationResult): DiarizationResult {
        val talk = result.turns.groupBy { it.speaker }.mapValues { (_, t) -> SpeakerMerge.unionMs(t.map { it.range }) }
        val total = talk.values.sum()
        val ids = talk.keys.sortedWith(compareBy({ it.value.length }, { it.value }))
        val stay = ids.filterNot { talk.getValue(it) < MIN_MS && talk.getValue(it) * SHARE < total }
        if (stay.size == ids.size) return result
        val new = stay.mapIndexed { i, id -> id to ids[i] }.toMap()
        return DiarizationResult(
            result.turns.map { it.copy(speaker = new[it.speaker] ?: SpeakerId(SpeakerMerge.UNKNOWN)) },
            result.embeddings.filterKeys { it in new }.mapKeys { new.getValue(it.key) },
        )
    }
}
