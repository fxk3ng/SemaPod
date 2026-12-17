/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.sema.core.ask.LibraryAnswer
import app.semapod.sema.core.ask.Passage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** S4-08d: asking, and the four ways it can end. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class AskCardTest {
    @get:Rule val compose = createComposeRule()
    private val rye = Passage(7, "Warum Roggen?", 90_000, "Roggen braucht mehr Wasser")
    private val mail = Passage(8, null, 5_000, "Noch eine Frage zum Roggen")

    @Test
    fun aQuestionIsAskedAndItsSourcePlays() {
        val asked = mutableListOf<String>()
        val played = mutableListOf<Pair<Long, Long>>()
        var state by mutableStateOf(AskState())
        val actions = TodayActions({ id, at -> played += id to at })
        compose.setContent { Column { AskCard(state, { asked += it }, actions) } }
        compose.onNode(hasSetTextAction()).performTextInput("Wieviel Wasser?")
        compose.onNodeWithContentDescription("Ask").performClick()
        assertEquals(listOf("Wieviel Wasser?"), asked)
        val answer = LibraryAnswer("Mehr als bei Weizen.", listOf(rye), listOf(mail))
        state = AskState("Wieviel Wasser?", answer = answer, shows = mapOf(7L to "Backstube"))
        compose.onNodeWithText("Mehr als bei Weizen.").assertExists()
        compose.onNodeWithText("Backstube").assertExists()
        compose.onNodeWithText("Warum Roggen?").performClick()
        compose.onNodeWithText("Noch eine Frage zum Roggen…").performClick()
        assertEquals(listOf(7L to 90_000L, 8L to 5_000L), played)
    }

    @Test
    fun withoutAnAnswerItSaysWhy() {
        var state by mutableStateOf(AskState("?", answer = LibraryAnswer("", emptyList(), emptyList())))
        compose.setContent { Column { AskCard(state, {}, TodayActions()) } }
        compose.onNodeWithText("None of your transcripts", substring = true).assertExists()
        state = AskState("?", answer = LibraryAnswer(null, emptyList(), listOf(rye)))
        compose.onNodeWithText("No model on this phone", substring = true).assertExists()
        state = AskState("?", answer = LibraryAnswer("", emptyList(), listOf(rye)))
        compose.onNodeWithText("The passages don’t answer it", substring = true).assertExists()
    }
}
