/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.sema.core.people.WikiHuman
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** S4-07: correcting who someone is. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class PersonSearchDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun nothingIsLookedUpBeforeTheListenerAsks() {
        val asked = mutableListOf<String>()
        val picked = mutableListOf<String>()
        var search by mutableStateOf<PersonSearch>(PersonSearch.Idle)
        compose.setContent { PersonSearchDialog("Stefan Kunze", search, { asked += it }, { picked += it }, {}) }
        assertEquals(emptyList<String>(), asked)
        compose.onNodeWithText("Search").performClick()
        assertEquals(listOf("Stefan Kunze"), asked)
        search = PersonSearch.Found(emptyList())
        compose.onNodeWithText("Nobody of that name on Wikidata.").assertExists()
        search = PersonSearch.Found(listOf(WikiHuman("Q2", "Stefan Kunze", description = "Journalist")))
        compose.onNodeWithText("Journalist").performClick()
        assertEquals(listOf("Q2"), picked)
    }
}
