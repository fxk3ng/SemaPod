/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ClipEditorScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val source = ClipSource(
        episodeId = 1,
        title = "Folge 12",
        podcast = "Backstube",
        link = null,
        audioUrl = "https://example.org/12.mp3",
        localUri = null,
        durationMs = 600_000,
    )
    private val data = ClipData(
        source = source,
        lines = listOf(ClipLine(60_000, 64_000, "Heute geht es um Sauerteig.", "Anna")),
        chapters = listOf(Chapter(0, null, "Sauerteig", ChapterSource.AI)),
    )

    private fun show(playerMs: Long? = null) = compose.setContent {
        ClipEditorScreen(data, ClipRange(60_000, 90_000), playerMs, onDownload = {}, onBack = {})
    }

    @Test
    fun edgesMoveByTenthsAndSeconds() {
        show()
        compose.onNodeWithText("1:00.0").assertExists()
        compose.onAllNodesWithText("+0.1 s")[0].performScrollTo().performClick()
        compose.onNodeWithText("1:00.1").assertExists()
        compose.onAllNodesWithText("−1 s")[1].performScrollTo().performClick()
        compose.onNodeWithText("1:29.0").assertExists()
        // The large readout: the length, and both edges below it.
        compose.onNodeWithText("0:28.9").assertExists()
        compose.onNodeWithText("1:00.1 – 1:29.0").assertExists()
    }

    @Test
    fun theStartWordsShowAndTheChapterIsTheHeading() {
        show()
        compose.onNodeWithText("Starts: “Heute geht es um Sauerteig. …”").assertExists()
        compose.onAllNodesWithText("Sauerteig")[0].assertExists()
    }

    @Test
    fun withoutADownloadOnlyTextCanBeShared() {
        show()
        compose.onNodeWithText("MP3").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Opus").assertIsNotEnabled()
        compose.onNodeWithText("Text").assertIsEnabled()
        compose.onNodeWithText("Download").assertExists()
        compose.onNodeWithText("Titles, times, summary and what is said, with the speakers' names").assertExists()
    }

    @Test
    fun aFadeCanHaveAnyLengthAndShowsOnItsButton() {
        show()
        compose.onNodeWithText("Fade in").performScrollTo().performClick()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(1_500f) }
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("1.5 s").assertExists()
        compose.onNodeWithText("Fade in").assertDoesNotExist()
    }

    @Test
    fun theZoomButtonsAndTheOverviewAreThere() {
        show()
        compose.onNodeWithContentDescription("Zoom in").assertExists()
        compose.onNodeWithContentDescription("Zoom out").assertExists()
        compose.onNodeWithText("Clip").assertExists()
    }

    @Test
    fun saveAndShareAreAlwaysThere() {
        show()
        compose.onNodeWithText("Save").assertIsDisplayed()
        compose.onNodeWithText("Share").assertIsDisplayed()
    }

    @Test
    fun anEdgeCanBeSetToThePlayersPosition() {
        show(playerMs = 75_500)
        compose.onAllNodesWithContentDescriptionCount("Set to the player's position").let { assertEquals(2, it) }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithContentDescriptionCount(
        text: String,
    ) = onAllNodes(androidx.compose.ui.test.hasContentDescription(text)).fetchSemanticsNodes().size

    @Test
    fun adsInTheClipCanBeLeftOut() {
        compose.setContent {
            ClipEditorScreen(
                data.copy(ads = listOf(ClipRange(70_000, 80_000))),
                ClipRange(60_000, 90_000),
                null,
                onDownload = {},
                onBack = {},
            )
        }
        compose.onNodeWithText("0:30.0").assertExists()
        compose.onNodeWithText("Without ads").performScrollTo().performClick()
        compose.onNodeWithText("0:20.0").assertExists()
        compose.onNodeWithText("Player sound").assertDoesNotExist()
    }

    @Test
    fun aClipIsKeptWithItsNameAndTagsAndOpensAsItWas() {
        val kept = mutableListOf<KeptClip>()
        val old = KeptClip(7, ClipRange(60_000, 90_000), "Mehl", "", listOf("Brot"), ClipFades(inMs = 500))
        compose.setContent {
            ClipEditorScreen(data, old.range, null, {}, {}, kept = old, onKeep = { kept += it })
        }
        compose.onAllNodesWithText("+0.1 s")[0].performScrollTo().performClick()
        compose.onNodeWithContentDescription("Keep clip").performClick()
        compose.onNodeWithText("Mehl").assertExists()
        compose.onNodeWithText("Keep").performClick()
        assertEquals(listOf(old.copy(range = ClipRange(60_100, 90_000))), kept)
    }
}
