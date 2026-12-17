/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.playlists

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.sema.data.playback.PlaylistSummary
import app.semapod.ui.episodes.EpisodeActions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S5-16: the chooser's ticks, the overview, and a playlist page's Play / Add to queue / remove. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class PlaylistUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun theChooserTicksWhatTheEpisodeIsInAndTogglesIt() {
        val toggled = mutableListOf<Pair<Long, Boolean>>()
        var created = 0
        compose.setContent {
            PlaylistChooser(
                listOf(PlaylistSummary(1, "Run", 2, 0, null), PlaylistSummary(2, "Drive", 0, 0, null)),
                member = setOf(1L),
                onToggle = { id, on -> toggled += id to on },
                onNew = { created++ },
                onDismiss = {},
            )
        }
        compose.onNodeWithText("Run").performClick()
        compose.onNodeWithText("Drive").performClick()
        assertEquals(listOf(1L to false, 2L to true), toggled)
        compose.onNodeWithText("New playlist").performClick()
        assertEquals(1, created)
    }

    @Test
    fun theOverviewShowsCountAndLength() {
        var opened = -1L
        compose.setContent {
            PlaylistsOverview(listOf(PlaylistSummary(4, "Drive", 3, 5_400, null)), onOpen = { opened = it }, onNew = {})
        }
        compose.onNodeWithText("3 episodes", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Drive").performClick()
        assertEquals(4L, opened)
    }

    @Test
    fun playPutsThePlayableEpisodesInOrderAndXTakesOneOut() {
        var played = emptyList<Long>()
        var queued = emptyList<Long>()
        val removed = mutableListOf<Long>()
        compose.setContent {
            PlaylistScreen(
                name = "Drive",
                rows = listOf(row(3), row(1), row(2, playable = false)),
                actions = EpisodeActions(playAll = { played = it }, enqueueAll = { queued = it }),
                playlistActions = PlaylistActions(remove = { removed += it }),
                onBack = {},
            )
        }
        compose.onNodeWithText("Play").performClick()
        compose.onNodeWithText("Add to queue").performClick()
        assertEquals(listOf(3L, 1L), played)
        assertEquals(listOf(3L, 1L), queued)
        compose.onAllNodesWithContentDescription("Remove from playlist")[1].performClick()
        assertEquals(listOf(1L), removed)
    }

    @Test
    fun anEmptyPlaylistSaysHowToFillIt() {
        compose.setContent {
            PlaylistScreen("Drive", emptyList(), EpisodeActions(), PlaylistActions(), onBack = {})
        }
        compose.onNodeWithText("Add to playlist…", substring = true).assertIsDisplayed()
    }

    private fun row(id: Long, playable: Boolean = true) = EpisodeListRow(
        episode = EpisodeEntity(
            id = id, podcastId = 1, stableId = "e$id", guid = null, title = "E$id", summary = null,
            contentHtml = null, link = null, pubDateMs = id,
            enclosureUrl = if (playable) "https://cdn.example/$id.mp3" else null,
            enclosureType = null, enclosureBytes = null, durationS = 100, season = null, episodeNumber = null,
            episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null,
            firstSeenMs = 0,
        ),
        podcastTitle = "P", podcastImageUrl = null, positionMs = null, stateDurationMs = null,
        completed = null, lastPlayedMs = null, downloadState = null, bytesDone = null, bytesTotal = null,
        favorite = false,
    )
}
