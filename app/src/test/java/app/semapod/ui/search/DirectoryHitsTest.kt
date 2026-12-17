/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.player.discovery.IndexPodcast
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S5-15: Subscribe or Unsubscribe, whichever applies, in the directory results. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class DirectoryHitsTest {
    @get:Rule val compose = createComposeRule()

    private val subscribed = mutableListOf<String>()
    private val unsubscribed = mutableListOf<Long>()
    private val previewed = mutableListOf<String>()
    private val opened = mutableListOf<Long>()

    private fun show(subscribedIds: Map<String, Long>) = compose.setContent {
        val state = SearchUiState(
            directory = DirectoryResults.Found(listOf(podcast("Ridge Talk", A), podcast("Valley Voices", B))),
            subscribed = subscribedIds,
        )
        LazyColumn {
            val subscription =
                DirectorySubscription({ subscribed += it.title }, { unsubscribed += it }, { previewed += it.feedUrl })
            directoryHits(state, subscription, { opened += it })
        }
    }

    @Test
    fun aSubscribedPodcastOffersUnsubscribeAfterAsking() {
        show(mapOf(A to SUBSCRIBED_ID))
        compose.onNodeWithText("Subscribe").performClick()
        assertEquals(listOf("Valley Voices"), subscribed)
        compose.onNodeWithText("Unsubscribe").performClick()
        assertEquals(emptyList<Long>(), unsubscribed)
        // The dialog's title and its button both say it; the button is the last.
        val buttons = compose.onAllNodesWithText("Unsubscribe").fetchSemanticsNodes().size
        compose.onAllNodesWithText("Unsubscribe")[buttons - 1].performClick()
        assertEquals(listOf(SUBSCRIBED_ID), unsubscribed)
    }

    /** S5-52: looking at a podcast no longer subscribes to it. */
    @Test
    fun aTapOpensThePodcastAlsoBeforeSubscribing() {
        show(mapOf(A to SUBSCRIBED_ID))
        compose.onNodeWithText("Ridge Talk").performClick()
        compose.onNodeWithText("Valley Voices").performClick()
        assertEquals(listOf(SUBSCRIBED_ID), opened)
        assertEquals(listOf(B), previewed)
        assertEquals(emptyList<String>(), subscribed)
    }

    private fun podcast(title: String, feed: String) = IndexPodcast(
        id = 0, podcastGuid = null, title = title, feedUrl = feed, link = null, description = null, author = null,
        artworkUrl = null, language = null, explicit = null, episodeCount = null, categories = emptyList(),
        medium = null, lastUpdateEpochS = null, trendScore = null,
    )

    private companion object {
        const val A = "https://e.org/a"
        const val B = "https://e.org/b"
        const val SUBSCRIBED_ID = 7L
    }
}
