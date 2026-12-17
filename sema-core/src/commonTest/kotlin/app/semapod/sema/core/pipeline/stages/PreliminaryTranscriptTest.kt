/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.Word
import app.semapod.sema.core.sem.SemWord
import kotlin.test.Test
import kotlin.test.assertEquals

class PreliminaryTranscriptTest {
    private fun w(t: String, s: Long) = Word(t, s, s + 400, 0.9f)

    @Test
    fun finishedWindowsBecomeSpeakerlessLinesWithoutBoundaryRepeats() {
        val chunks = mapOf(
            1 to WordCodec.encode(listOf(w("boundary", 29_800), w("second", 30_400))),
            0 to WordCodec.encode(listOf(w("first", 0), w("line", 500), w("boundary", 29_800))),
            2 to "not json",
        )
        val lines = PreliminaryTranscript.fromAsrChunks(chunks)
        // 0.5 s → 29.8 s is a pause over 1.5 s: two lines. The repeated boundary word appears once.
        assertEquals(listOf("first line", "boundary second"), lines.map { it.text })
        assertEquals(setOf(SpeakerMerge.UNKNOWN), lines.map { it.speakerId }.toSet())
        assertEquals(listOf(0L, 29_800L), lines.map { it.startMs })
    }

    @Test
    fun wordsIgnoreAnySpeakerAlreadySet() {
        val words = listOf(SemWord("a", 0, 100, 1f, speakerId = "S1"), SemWord("b", 200, 300, 1f, speakerId = "S2"))
        assertEquals(listOf("a b"), PreliminaryTranscript.fromWords(words).map { it.text })
        assertEquals(emptyList(), PreliminaryTranscript.fromAsrChunks(emptyMap()))
    }
}
