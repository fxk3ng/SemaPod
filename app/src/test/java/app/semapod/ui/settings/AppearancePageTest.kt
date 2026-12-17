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
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.semapod.ui.theme.AppTheme
import app.semapod.ui.theme.Appearance
import app.semapod.ui.theme.Corners
import app.semapod.ui.theme.Hue
import app.semapod.ui.theme.Palette
import app.semapod.ui.theme.SemaPodTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S5-32: themes, palettes, own colours and shapes, each applied at once. */
@RunWith(RobolectricTestRunner::class)
// No sdk or screen size here: with them a text field in a dialog never goes idle under Robolectric.
@Config(application = android.app.Application::class)
class AppearancePageTest {
    @get:Rule val compose = createComposeRule()

    private var appearance by mutableStateOf(Appearance())

    private fun show() = compose.setContent {
        SemaPodTheme(darkTheme = false, appearance = appearance) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppearancePage(appearance, { appearance = it(appearance) })
            }
        }
    }

    @Test
    fun aThemeThenAPaletteThenAShape() {
        show()
        compose.onNodeWithText("Material You").assertIsSelected()
        compose.onNodeWithText("Magazine").performClick()
        assertEquals(AppTheme.MAGAZINE.look, appearance.look)

        compose.onNodeWithText("Ocean").performScrollTo().performClick()
        compose.onNodeWithText("Ocean").assertIsSelected()
        assertEquals(AppTheme.MAGAZINE.look.copy(palette = Palette.OCEAN), appearance.look)

        compose.onNodeWithText("Corners").performScrollTo().performClick()
        compose.onNodeWithText("Very rounded").performClick()
        assertEquals(Corners.VERY_ROUND, appearance.look.corners)
    }

    @Test
    fun oneColourByItsCodeBecomesPartOfTheOwnPalette() {
        appearance = Appearance(look = AppTheme.NORDIC.look)
        show()
        compose.onNodeWithTag("color_ACCENT").performScrollTo().performClick()
        compose.onNodeWithTag("color_hex").performTextReplacement("#E0A100")
        compose.onNodeWithText("Use").performClick()
        assertEquals(Palette.OWN, appearance.look.palette)
        assertEquals(Palette.FJORD.seeds!!.main, appearance.own.main)
        val typed = Hue.of(androidx.compose.ui.graphics.Color(0xFFE0A100))
        assertEquals(typed.degrees, Hue.of(appearance.own.accent).degrees, 3.0)
        assertEquals(typed.chroma, Hue.of(appearance.own.accent).chroma, 0.02)
    }
}
