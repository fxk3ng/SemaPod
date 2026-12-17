/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.player.playback.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** S5-62: the podcast's name in the player opens its page. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class PlayerPodcastLinkTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun thePodcastsNameOpensItsPage() {
        val opened = mutableListOf<Long>()
        val state =
            PlayerUiState(connected = true, episodeId = 7, title = "Moss and Stone", podcastTitle = "Ridge Talk")
        compose.setContent {
            PlayerScreen(state, PlayerContent(podcastId = 3), PlayerActions(), {}, {}, onOpenPodcast = { opened += it })
        }
        compose.onNodeWithText("Ridge Talk").performClick()
        assertEquals(listOf(3L), opened)
    }
}
