/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.screens.EpisodeSamples
import app.semapod.sema.core.publisher.Highlight
import app.semapod.sema.core.publisher.PublisherExtras
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** S5-57: the publisher's highlights play from where they start; the discussion opens in the browser. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class PublisherPicksTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun highlightsPlayAndCommentsOpen() {
        val sample = EpisodeSamples.row(7, "Crossing the Col", "Ridge Talk", 1.0, 60)
        val row = sample.copy(
            episode = sample.episode.copy(
                highlightsJson = PublisherExtras.encodeHighlights(
                    listOf(Highlight(73_000, 60_000, "The wrong fork"), Highlight(5_000, 12_000)),
                ),
                commentsUrl = "https://social.example.org/@anna/12",
            ),
        )
        val played = mutableListOf<Pair<Long, Long>>()
        val actions = EpisodeActions(playFrom = { id, ms -> played += id to ms })
        compose.setContent { PublisherPicks(row, actions) }
        compose.onNodeWithText("The wrong fork · 1:13–2:13").performClick()
        compose.onNodeWithText("0:05–0:17").performClick()
        assertEquals(listOf(7L to 73_000L, 7L to 5_000L), played)

        compose.onNodeWithText("Comments on this episode").performClick()
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertEquals("https://social.example.org/@anna/12", shadowOf(app).nextStartedActivity?.dataString)
    }
}
