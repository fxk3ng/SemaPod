/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.player.discovery.Book
import app.semapod.player.discovery.PersonFacts
import app.semapod.player.discovery.PersonProfile
import app.semapod.player.discovery.ShowAppearance
import app.semapod.sema.core.people.SpokenPart
import app.semapod.sema.core.people.SpokenTopic
import app.semapod.sema.core.people.WikiHuman
import app.semapod.sema.core.sem.KeyQuote
import app.semapod.sema.data.people.PersonAppearance
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S5-20: the person page shows the sources' content itself, opens shows we have and subscribes to others. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class PersonPageTest {
    @get:Rule val compose = createComposeRule()

    private val person = PersonView(
        nameKey = "wolfram m seidel",
        name = "Wolfram M. Seidel",
        host = false,
        qid = "Q1",
        description = "deutscher Filmkritiker",
        extract = "Short lead.",
        imageUrl = null,
        pageUrl = null,
        options = emptyList(),
    )

    @Test
    fun factsIntroAndShowsAreOnThePage() {
        val opened = mutableListOf<Long>()
        val subscribed = mutableListOf<String>()
        val previewed = mutableListOf<String>()
        val state = PersonPageState(
            person = person,
            profile = PersonProfile(
                intro = "Wolfram M. Seidel ist ein Filmkritiker.\nEr betreibt einen Kanal.",
                introLang = "de",
                introTitle = "Wolfram M. Seidel",
                facts = PersonFacts(born = "1986", occupations = listOf("Filmkritiker", "Podcaster")),
                books = listOf(Book("Influencer", "2021")),
            ),
            shows = listOf(
                ShowAppearance("Die Filmanalyse", "https://a.example/f", null, 29, hosts = true),
                ShowAppearance("Geld für Morgen", "https://b.example/f", null, 9, hosts = true),
            ),
            subscribed = mapOf("https://a.example/f" to 7L),
            loaded = true,
        )
        compose.setContent {
            PersonPage(
                state = state,
                actions = PersonPageActions({}, { opened += it }, onBack = {}, onPreview = { previewed += it }),
                onChoose = {},
                onSubscribe = { subscribed += it },
            )
        }
        compose.onNodeWithText("Wolfram M. Seidel").assertIsDisplayed()
        compose.onNodeWithText("Filmkritiker, Podcaster").assertIsDisplayed()
        compose.onNodeWithText("Er betreibt einen Kanal.").assertExists()
        val list = compose.onNodeWithTag(PERSON_PAGE)
        list.performScrollToNode(hasText("Die Filmanalyse"))
        compose.onNodeWithText("Die Filmanalyse").performClick()
        assertEquals(listOf(7L), opened)
        compose.onNodeWithText("Geld für Morgen").performClick() // S5-52: not in the library
        assertEquals(listOf("https://b.example/f"), previewed)
        compose.onNodeWithText("Subscribe").performClick()
        assertEquals(listOf("https://b.example/f"), subscribed)
        list.performScrollToNode(hasText("Influencer"))
        list.performScrollToNode(hasText("Text from the Wikipedia article “Wolfram M. Seidel”, CC BY-SA 4.0"))
        compose.onNodeWithText("Text from the Wikipedia article “Wolfram M. Seidel”, CC BY-SA 4.0").assertExists()
    }

    @Test
    fun namesakesAreChosenOnThePage() {
        val chosen = mutableListOf<String?>()
        compose.setContent {
            PersonPage(
                state = PersonPageState(
                    person = person.copy(
                        qid = null,
                        description = null,
                        options = listOf(WikiHuman("Q2", "Stefan Kunze", description = "Journalist")),
                    ),
                    loaded = true,
                ),
                actions = PersonPageActions({}, {}, {}),
                onChoose = { chosen += it },
                onSubscribe = {},
            )
        }
        compose.onNodeWithTag(PERSON_PAGE).performScrollToNode(hasText("None of these"))
        compose.onNodeWithText("Journalist").performClick()
        compose.onNodeWithText("None of these").performClick()
        assertEquals(listOf("Q2", null), chosen)
    }

    /** S4-07: talk time, topics and quotes; a tap plays the episode from there. */
    @Test
    fun whatTheySayIsOnThePageAndPlays() {
        val played = mutableListOf<Long>()
        val state = PersonPageState(
            person = person,
            spoken = SpokenPart(
                talkMs = 34 * 60_000L,
                totalMs = 58 * 60_000L,
                topics = listOf(SpokenTopic("Kino und Krise", 754_000, 300_000)),
                quotes = listOf(KeyQuote(900_000, 905_000, "S1", "Ein Film ist nie nur ein Film.")),
            ),
            talk = mapOf(1L to 34 * 60_000L, 2L to 26 * 60_000L),
            appearances = listOf(PersonAppearance(2, "Folge 3", "Filmclub", 0)),
            loaded = true,
        )
        compose.setContent { PersonPage(state, PersonPageActions({}, {}, {}, { played += it }), {}, {}) }
        val list = compose.onNodeWithTag(PERSON_PAGE)
        list.performScrollToNode(hasText("Kino und Krise"))
        compose.onNodeWithText("Speaks for 34 min of 58 min").assertExists()
        compose.onNodeWithText("1 h in 2 episodes of your library").assertExists()
        compose.onNodeWithText("Kino und Krise").performClick()
        compose.onNodeWithText("“Ein Film ist nie nur ein Film.”").performScrollTo().performClick()
        assertEquals(listOf(754_000L, 900_000L), played)
        list.performScrollToNode(hasText("Speaks for 26 min"))
    }

    @Test
    fun someoneElseIsSearchedOnlyWhenLookupsAreAllowed() {
        var opened = 0
        var state by mutableStateOf(PersonPageState(person = person.copy(qid = null), loaded = true))
        compose.setContent { PersonPage(state, PersonPageActions({}, {}, {}), {}, {}, onSomeoneElse = { opened++ }) }
        compose.onNodeWithText("Someone else…").performScrollTo().performClick()
        assertEquals(1, opened)
        state = state.copy(lookup = false)
        compose.onNodeWithText("Someone else…").assertDoesNotExist()
    }
}
