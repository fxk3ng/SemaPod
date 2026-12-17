/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.tuning

import app.semapod.ai.api.AsrQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** S5-45, ADR-028: the slider's levels and how they are kept. */
class AnalysisTuningTest {
    @Test
    fun everyStepOfTheSliderIsFasterOrEqualInEveryValue() {
        AnalysisTuning.LEVELS.zipWithNext().forEach { (slower, faster) ->
            assertTrue(slower != faster)
            assertTrue(slower.speech <= faster.speech && slower.adBreaks <= faster.adBreaks)
            assertTrue(slower.matching <= faster.matching && slower.adSearch <= faster.adSearch)
            assertTrue(slower.speakerStepMs <= faster.speakerStepMs)
            assertTrue(!slower.trustNames || faster.trustNames)
            assertTrue(slower.checkChapters || !faster.checkChapters)
        }
    }

    @Test
    fun valuesSurviveThePreferencesAndUnknownOnesAreBalanced() {
        AnalysisTuning.LEVELS.forEach { assertEquals(it, AnalysisTuning.decode(it.encode())) }
        assertEquals(
            AnalysisTuning.BALANCED.copy(speakerStepMs = 5_000),
            AnalysisTuning.decode("speech=WARP;speakerStepMs=5000;speakerThreads=64;checkChapters=maybe;new=1"),
        )
        assertEquals(AnalysisTuning.BALANCED, AnalysisTuning.decode(""))
    }

    @Test
    fun automaticIsAccurateOnlyWhenNobodyWaits() {
        assertEquals(AsrQuality.BEST, SpeechPace.AUTOMATIC.quality(unhurried = true))
        assertEquals(AsrQuality.FAST, SpeechPace.AUTOMATIC.quality(unhurried = false))
        assertEquals(AsrQuality.BEST, SpeechPace.BEST.quality(unhurried = false))
        assertEquals(AsrQuality.FASTEST, SpeechPace.FASTEST.quality(unhurried = true))
    }
}
