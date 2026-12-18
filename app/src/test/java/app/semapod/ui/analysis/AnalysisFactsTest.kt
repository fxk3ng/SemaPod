/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.analysis

import app.semapod.sema.data.sem.AnalysisRow
import org.junit.Assert.assertEquals
import org.junit.Test

class AnalysisFactsTest {
    private fun row(stages: String?, dai: Int = 0, reads: Int = 0) =
        AnalysisRow(1, "E", "P", null, true, stages, 1, dai, reads)

    /** The DAO's GROUP_CONCAT format: "stage<TAB>modelId" lines. */
    private fun stages(vararg p: Pair<String, String>) = p.joinToString(Char(LF).toString()) {
        it.first + Char(TAB) +
            it.second
    }

    @Test
    fun notAnalysedYet() {
        assertEquals(
            AnalysisFacts(TranscriptFact.NOT_YET, StepFact.NotYet, StepFact.NotYet),
            AnalysisFacts.of(row(null)),
        )
    }

    @Test
    fun publisherTranscriptSyncedWithNano() {
        val f = AnalysisFacts.of(
            row(
                stages(
                    "source" to "publisher:coarse",
                    "sync" to "mlkit-speech-basic",
                    "ads" to "gemini-nano-mlkit (2 failed)",
                ),
                dai = 3,
                reads = 1,
            ),
        )
        assertEquals(TranscriptFact.PUBLISHER, f.transcript)
        assertEquals(StepFact.Done("ML Kit speech", 3), f.sync)
        assertEquals(StepFact.Done("Gemini Nano", 1, failedWindows = 2), f.ads)
    }

    @Test
    fun skipsAndCueFallback() {
        val f = AnalysisFacts.of(
            row(stages("source" to "publisher:exact", "sync" to "skip:no recognizer", "ads" to "cues:BUSY"), reads = 2),
        )
        assertEquals(StepFact.Skipped("no recognizer"), f.sync)
        assertEquals(StepFact.CuesOnly("BUSY", 2), f.ads)
        assertEquals(
            StepFact.Skipped("no transcript"),
            AnalysisFacts.of(row(stages("ads" to "skip:no transcript"))).ads,
        )
    }

    @Test
    fun noPublisherTranscript() {
        assertEquals(TranscriptFact.TRANSCRIBING, AnalysisFacts.of(row(stages("source" to "asr"))).transcript)
        val done = row(stages("source" to "asr", "asr" to "mlkit-speech-basic"))
        assertEquals(TranscriptFact.ON_DEVICE, AnalysisFacts.of(done).transcript)
        val none = row(stages("source" to "asr", "asr" to "skip:no recognizer"))
        assertEquals(TranscriptFact.NONE, AnalysisFacts.of(none).transcript)
        assertEquals("Gemini Nano + cache", AnalysisFacts.modelName("gemini-nano-mlkit+cache"))
    }

    /** S5-77: the first pass over the likely ad breaks shows the model's name, not "early:gemini-nano-mlkit". */
    @Test
    fun theLikelyBreaksFirst() {
        assertEquals(
            StepFact.Done("Gemini Nano", 0, early = true),
            AnalysisFacts.of(row(stages("ads" to "early:gemini-nano-mlkit"))).ads,
        )
    }
}

private const val TAB = 9
private const val LF = 10
