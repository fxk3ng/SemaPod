/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import app.semapod.analysis.TuningChoice
import app.semapod.sema.core.tuning.AnalysisTuning
import app.semapod.ui.theme.SemaPodTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S5-45: one slider, or each value on its own. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TuningSectionTest {
    @get:Rule val compose = createComposeRule()

    private var choice by mutableStateOf(TuningChoice())

    private fun show() = compose.setContent {
        SemaPodTheme(darkTheme = false) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TuningSection(
                    choice,
                    { choice = TuningChoice(it) },
                    { on -> choice = choice.copy(custom = if (on) choice.tuning else null) },
                    { choice = choice.copy(custom = it) },
                )
            }
        }
    }

    @Test
    fun theSliderSetsAllValuesAndAdvancedOneAtATime() {
        show()
        compose.onNodeWithText("Balanced").assertExists()
        compose.onNodeWithContentDescription("Quality and speed")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        compose.onNodeWithText("Speakers are told apart least reliably", substring = true).assertExists()
        assertEquals(TuningChoice(4), choice)

        compose.onNodeWithText("Advanced").performClick()
        compose.onNodeWithText("5 s").performScrollTo().assertIsSelected()
        compose.onNodeWithText("1 s").performClick()
        assertEquals(AnalysisTuning.LEVELS[4].copy(speakerStepMs = 1_000), choice.tuning)

        compose.onNodeWithText("Basic").performScrollTo().performClick()
        assertEquals(TuningChoice(4), choice)
    }
}
