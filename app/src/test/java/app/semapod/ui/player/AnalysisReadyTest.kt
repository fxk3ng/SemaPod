/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import app.semapod.ads.AdMark
import app.semapod.sema.data.sem.SemStageEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/** Felix 2026-12-08: what needs the analysis is greyed out until it can act. */
class AnalysisReadyTest {
    private fun stage(key: String, model: String = "m") = SemStageEntity(1, key, model, 1, "h", 1)

    @Test
    fun nothingAnalysedYetNothingReady() {
        assertEquals(AnalysisReady(loudness = false, ads = false), AnalysisReady.of(emptyList(), emptyList()))
    }

    @Test
    fun theLoudnessStageMakesEvenLoudnessReadyTheAdSearchTheAdModes() {
        assertEquals(
            AnalysisReady(loudness = true, ads = true),
            AnalysisReady.of(listOf(stage("asr"), stage("ads"), stage("loudness", "bs1770")), emptyList()),
        )
        // The ad search ran and found nothing: still ready (nothing to skip is an answer).
        assertEquals(AnalysisReady(loudness = false, ads = true), AnalysisReady.of(listOf(stage("ads")), emptyList()))
    }

    @Test
    fun aSkippedStageMadeNothingButAdMarksFromElsewhereCount() {
        val skipped = listOf(stage("ads", "skip:no transcript"), stage("loudness", "skip:no audio"))
        assertEquals(AnalysisReady(loudness = false, ads = false), AnalysisReady.of(skipped, emptyList()))
        val marks = listOf(AdMark(0, 30_000, skip = true, inserted = false))
        assertEquals(AnalysisReady(loudness = false, ads = true), AnalysisReady.of(skipped, marks))
    }
}
