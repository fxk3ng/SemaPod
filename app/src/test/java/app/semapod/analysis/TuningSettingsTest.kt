/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import app.semapod.ai.api.AsrQuality
import app.semapod.sema.core.tuning.AnalysisTuning
import app.semapod.sema.core.tuning.SpeechPace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S5-45: what the slider and the single values keep, and where an older choice ends up. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TuningSettingsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun reopened() = TuningSettings(context)

    @Test
    fun advancedStartsFromTheSliderAndBasicGoesBackToIt() {
        val settings = TuningSettings(context)
        assertEquals(AnalysisTuning.BALANCED, settings.tuning())

        settings.setLevel(3)
        settings.setAdvanced(true)
        assertEquals(AnalysisTuning.LEVELS[3], settings.choice.value.custom)

        val own = AnalysisTuning.LEVELS[3].copy(speech = SpeechPace.FASTEST, checkChapters = false)
        settings.set(own)
        assertEquals(own, reopened().tuning())
        assertEquals(AsrQuality.FASTEST, reopened().quality())

        reopened().setAdvanced(false)
        assertNull(reopened().choice.value.custom)
        assertEquals(AnalysisTuning.LEVELS[3], reopened().tuning())
    }

    @Test
    fun theOldTranscriptionSettingDecidesWhereTheSliderStarts() {
        fun from(mode: String): Int {
            context.getSharedPreferences("analysis", Context.MODE_PRIVATE).edit {
                clear()
                putString("transcription_mode", mode)
            }
            return reopened().choice.value.level
        }
        assertEquals(listOf(1, 2, 3), listOf("BEST", "AUTOMATIC", "FAST").map(::from))
        assertEquals(SpeechPace.BEST, AnalysisTuning.LEVELS[from("BEST")].speech)
        assertEquals(SpeechPace.FAST, AnalysisTuning.LEVELS[from("FAST")].speech)
    }
}
