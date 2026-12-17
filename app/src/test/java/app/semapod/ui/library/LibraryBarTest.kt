/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S5-34: three equal buttons over the width, the categories below them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class LibraryBarTest {
    @get:Rule val compose = createComposeRule()

    private var layout = LibraryLayout()

    private fun show() = compose.setContent {
        MaterialTheme {
            LibraryBar(
                actions = libraryButtons(layout, { layout = it }, {}, {}),
                categories = { CategoryChips(listOf("News", "Science"), null, {}) },
            )
        }
    }

    private fun button(description: String) =
        compose.onNodeWithContentDescription(description).getUnclippedBoundsInRoot()

    @Test
    fun onAPhoneTheCategoriesAreBelowTheButtons() {
        show()
        val sort = button("Sort")
        assertEquals(sort.top, button("Add podcast").top)
        assertTrue(button("Add podcast").right > 300.dp)
        assertTrue(compose.onNodeWithText("News").getUnclippedBoundsInRoot().top > sort.bottom)
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-xhdpi")
    fun inLandscapeTheyShareOneRow() {
        show()
        val news = compose.onNodeWithText("News").getUnclippedBoundsInRoot()
        assertTrue(news.right < button("Sort").left)
        assertTrue(news.top < button("Sort").bottom && news.bottom > button("Sort").top)
    }

    @Test
    fun theViewButtonOpensTheChoice() {
        show()
        compose.onNodeWithContentDescription("View: List").performClick()
        compose.onNodeWithText("Grid").performClick()
        assertEquals(LibraryView.GRID, layout.view)
    }
}
