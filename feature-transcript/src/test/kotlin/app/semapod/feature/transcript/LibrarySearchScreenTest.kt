/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.semapod.sema.core.search.ChapterCard
import app.semapod.sema.core.search.MatchKind
import app.semapod.sema.core.search.Snippet
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibrarySearchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(LibrarySearchState())
    private val plays = mutableListOf<Pair<Long, Long>>()
    private val queries = mutableListOf<String>()

    private fun show() = compose.setContent {
        MaterialTheme {
            LibrarySearchScreen(state, onQueryChange = { queries += it }, onPlay = { e, ms ->
                plays +=
                    e to ms
            })
        }
    }

    private val chapterCard = ChapterCard(
        episodeId = 7, chapterIndex = 1, chapterTitle = "Rye starters", chapterStartMs = 600_000, hitMs = 601_000,
        snippet = "we feed the ${Snippet.OPEN}starter${Snippet.CLOSE} daily",
        matches = setOf(
            MatchKind.TEXT,
            MatchKind.MEANING,
        ),
        textHits = 3, score = 0.03,
    )
    private val wholeEpisode = ChapterCard(
        episodeId = 9, chapterIndex = -1, chapterTitle = null, chapterStartMs = 0, hitMs = 3_725_000,
        snippet = "bread talk", matches = setOf(MatchKind.MEANING), textHits = 0, score = 0.01,
    )

    @Test
    fun cardsShowContextAndPlayFromTheMatchOrTheChapter() {
        state = LibrarySearchState(
            query = "starter",
            items = listOf(
                SearchResultItem(chapterCard, "Ep 12: Rye", "Bake Talk"),
                SearchResultItem(wholeEpisode, "Ep 3", "Other"),
            ),
            searched = true,
            semanticUsed = true,
        )
        show()
        compose.onNodeWithText("Rye starters  ·  10:01").assertIsDisplayed()
        compose.onNodeWithText("we feed the starter daily").assertIsDisplayed()
        compose.onNodeWithText("3 matches  ·  Similar meaning").assertIsDisplayed()
        compose.onNodeWithText("Whole episode  ·  1:02:05").assertIsDisplayed()

        compose.onNodeWithTag("result_7_1").performClick()
        compose.onNodeWithText("Play chapter").performClick() // only the chapter card has one
        compose.onNodeWithTag("result_9_-1").performClick()
        // The match minus 2 s, but never before the chapter start; then the chapter start.
        assertEquals(listOf(7L to 600_000L, 7L to 600_000L, 9L to 3_723_000L), plays)
        compose.onNodeWithText("Word matches only", substring = true).assertDoesNotExist()
    }

    @Test
    fun emptyAndWordsOnlyStatesAreExplained() {
        show()
        compose.onNodeWithText("Episodes with a transcript are searchable", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("library_search_field").performTextInput("rye")
        assertEquals(listOf("rye"), queries)

        state = LibrarySearchState(query = "zzz", searched = true)
        compose.onNodeWithText("Nothing found for “zzz”.").assertIsDisplayed()

        state =
            LibrarySearchState(
                query = "rye",
                items = listOf(SearchResultItem(chapterCard, "Ep", "Pod")),
                searched = true,
            )
        compose.onNodeWithText("Word matches only", substring = true).assertIsDisplayed()
    }
}
