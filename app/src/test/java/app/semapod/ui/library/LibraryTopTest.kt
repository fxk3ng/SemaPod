/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.sema.data.library.PodcastWithCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S5-15: no title over the library, "+" with its two ways in, the Journal's own masthead. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class LibraryTopTest {
    @get:Rule val compose = createComposeRule()

    private fun show(view: LibraryView, onOpenCatalog: () -> Unit = {}) = compose.setContent {
        LibraryScreen(
            subscriptions = listOf(
                PodcastWithCount(1, "https://e.org/a", "Ridge Talk", null, null, 1, null, false, 4, null),
            ),
            layout = LibraryLayout(view = view),
            onLayout = {},
            refreshing = false,
            busy = false,
            snackbar = remember { SnackbarHostState() },
            onRefresh = {},
            onSubscribe = { _, _ -> },
            itemActions = PodcastItemActions(),
            onOpenCatalog = onOpenCatalog,
        )
    }

    @Test
    fun theListHasNoTitleAndThePlusOffersAUrlOrTheCatalog() {
        var catalog = 0
        show(LibraryView.LIST) { catalog++ }
        compose.onNodeWithText("Library").assertDoesNotExist()
        compose.onNodeWithText("Journal").assertDoesNotExist()
        compose.onNodeWithContentDescription("Add podcast").performClick()
        compose.onNodeWithText("Add from the catalog").performClick()
        assertEquals(1, catalog)
        // The URL dialog itself never lets Robolectric's Compose go idle (its text field); the phone checks it.
        compose.onNodeWithContentDescription("Add podcast").performClick()
        compose.onNodeWithText("Add by URL").assertIsDisplayed()
    }

    @Test
    fun theJournalHeadsItselfAndKeepsTheActions() {
        show(LibraryView.JOURNAL)
        compose.onNodeWithText("Journal").assertIsDisplayed()
        compose.onNodeWithContentDescription("Add podcast").assertIsDisplayed()
    }

    @Test
    fun theMastheadShrinksWithTheScrollAndGrowsOnlyFromTheTop() {
        val offset = mutableFloatStateOf(0f)
        val c = Collapse(offset, RANGE)
        val drag = NestedScrollSource.UserInput
        // Scrolling down: the masthead takes the scroll until it is shrunk, then lets the rest through.
        assertEquals(-60f, c.connection.onPreScroll(Offset(0f, -60f), drag).y)
        assertEquals(0.6f, c.fraction, EPS)
        assertEquals(-40f, c.connection.onPreScroll(Offset(0f, -70f), drag).y)
        assertEquals(1f, c.fraction, EPS)
        // Scrolling up: the list goes first; the masthead grows only from what is left over at its top.
        assertEquals(0f, c.connection.onPreScroll(Offset(0f, 30f), drag).y)
        assertEquals(30f, c.connection.onPostScroll(Offset.Zero, Offset(0f, 30f), drag).y)
        assertTrue(c.fraction < 1f)
    }

    private companion object {
        const val RANGE = 100f
        const val EPS = 1e-4f
    }
}
