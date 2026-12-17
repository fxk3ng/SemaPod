/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TranscriptScreenTest {
    @get:Rule
    val compose = createComposeRule()

    /** 200 lines, 10 s each, alternating speakers; "sourdough" in every 50th line; chapters at 0 and 1000 s. */
    private val data = TranscriptData(
        lines = List(200) { i ->
            TranscriptLine(
                i,
                i * 10_000L,
                i * 10_000L + 9_000,
                if (i % 4 <
                    2
                ) {
                    "S0"
                } else {
                    "S1"
                },
                if (i % 50 == 7) "Line $i about sourdough" else "Line $i",
            )
        },
        speakerLabels = mapOf("S0" to "Anna", "S1" to "Ben"),
        chapters = listOf(
            Chapter(0, null, "Intro", ChapterSource.AI),
            Chapter(1_000_000, null, "Main part", ChapterSource.AI),
        ),
        analysed = true,
    )
    private var position by mutableLongStateOf(0L)
    private var current by mutableStateOf(data)
    private val seeks = mutableListOf<Long>()
    private val edits = mutableListOf<List<Chapter>>()

    private fun show() = compose.setContent {
        MaterialTheme {
            TranscriptScreen(current, position, onSeek = { seeks += it }, onChaptersChange = {
                edits += it
                current =
                    current.copy(chapters = it)
            }, onBack = {})
        }
    }

    @Test
    fun followsPlaybackAndTapSeeks() {
        show()
        compose.onNodeWithText("Line 0").assertIsDisplayed()
        position = 1_500_000 // line 150
        compose.waitForIdle()
        compose.onNodeWithText("Line 150").assertIsDisplayed()
        compose.onNodeWithText("Line 151").performClick()
        assertEquals(listOf(1_510_000L), seeks)
        // Speaker labels appear only where the speaker changes.
        compose.onNodeWithTag("speaker_148").assert(hasText("Anna")) // S1 → S0
        compose.onNodeWithTag("speaker_149").assertDoesNotExist() // still S0
        compose.onNodeWithTag("speaker_150").assert(hasText("Ben"))
    }

    @Test
    fun scrollingByHandStopsFollowingUntilJumpToNow() {
        position = 1_500_000
        show()
        compose.onNodeWithTag("transcript_list").performTouchInput { swipeDown() }
        // Labelled for TalkBack: Material3 reads the extended FAB's label from its icon (S5-06).
        compose.onNodeWithTag("follow_button").assertIsDisplayed().assert(hasContentDescription("Jump to now"))
        position = 1_900_000
        compose.waitForIdle()
        compose.onNodeWithText("Line 190").assertDoesNotExist()
        compose.onNodeWithTag("follow_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Line 190").assertIsDisplayed()
    }

    @Test
    fun searchCountsMatchesAndJumpsBetweenThem() {
        show()
        compose.onNodeWithContentDescription("Search in episode").performClick()
        compose.onNodeWithTag("search_field").performTextInput("SOURDOUGH")
        compose.onNodeWithTag("search_count").assertTextEquals("1 / 4")
        compose.onNodeWithContentDescription("Next match").performClick()
        compose.onNodeWithTag("search_count").assertTextEquals("2 / 4")
        compose.onNodeWithText("Line 57 about sourdough").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous match").performClick()
        compose.onNodeWithContentDescription("Previous match").performClick()
        compose.onNodeWithTag("search_count").assertTextEquals("4 / 4")
        compose.onNodeWithText("Line 157 about sourdough").assertIsDisplayed()
    }

    @Test
    fun chapterRailSeeksAndHeadersRenameAndMergeAsUserChapters() {
        show()
        compose.onNodeWithTag("chapter_chip_1").performClick()
        assertEquals(listOf(1_000_000L), seeks)

        compose.onNodeWithTag("chapter_header_0").performClick()
        compose.onNodeWithText("Rename chapter").performClick()
        compose.onNodeWithTag("rename_field").performTextReplacement("Welcome")
        compose.onNodeWithText("Save").performClick()
        assertEquals(listOf("Welcome", "Main part"), edits.last().map { it.title })
        assertEquals(setOf(ChapterSource.USER), edits.last().map { it.source }.toSet())
        compose.onNodeWithText("Your chapters").assertIsDisplayed()

        position = 1_000_000
        compose.waitForIdle()
        compose.onNodeWithTag("chapter_header_1").performClick()
        compose.onNodeWithText("Merge with previous chapter").performClick()
        assertEquals(listOf("Welcome"), edits.last().map { it.title })
    }

    @Test
    fun anEmptyTranscriptSaysSo() {
        current = TranscriptData()
        show()
        compose.onNodeWithText("No transcript for this episode yet.").assertIsDisplayed()
    }

    @Test
    fun aRunningAnalysisShowsItsStageAndALiveTranscript() {
        current = TranscriptData(
            lines = listOf(TranscriptLine(0, 0, 4_000, null, "So far so good")),
            preliminary = true,
            analysis = AnalysisStatus(StageId.ASR, 0.4f),
        )
        show()
        compose.onNodeWithText("Analysing: transcribing").assertIsDisplayed()
        compose.onNodeWithText("Live transcript", substring = true).assertIsDisplayed()
        compose.onNodeWithText("So far so good").assertIsDisplayed()

        current = current.copy(analysis = AnalysisStatus(null, null))
        compose.onNodeWithText("Analysis queued", substring = true).assertIsDisplayed()
        current = current.copy(analysis = null)
        compose.onNodeWithTag("analysis_banner").assertDoesNotExist()
    }

    @Test
    fun insertedAudioShowsANoticeAndNoCurrentLine() {
        current = data.copy(analysed = false, feedDurationMs = 2_000_000)
        position = 1_500_000
        compose.setContent {
            MaterialTheme {
                TranscriptScreen(current, position, onSeek = {
                    seeks += it
                }, onChaptersChange = {}, onBack = {}, durationMs = 2_127_000)
            }
        }
        compose.onNodeWithTag("inserted_notice").assertIsDisplayed()
        compose.onNodeWithText("2 min 7 s", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Line 150").assertDoesNotExist() // no follow to a wrong place
        compose.onNodeWithTag("follow_button").assertDoesNotExist()
        compose.onNodeWithText("Line 2").performClick() // tap-to-seek still works
        assertEquals(listOf(20_000L), seeks)
    }

    /** S4-01: a clip from the menu of a line: the line alone, or all its speaker says in one go. */
    @Test
    fun aLineOrAWholeTurnIsClipped() {
        val clips = mutableListOf<Pair<Long, Long>>()
        val lines = listOf("S0", "S1", "S1", "S0").mapIndexed { i, s ->
            TranscriptLine(i, i * 10_000L, i * 10_000L + 9_000, s, "Line $i")
        }
        compose.setContent {
            MaterialTheme {
                TranscriptScreen(data.copy(lines = lines, chapters = emptyList()), 0, {}, {}, {}, onClip = { a, b ->
                    clips += a to b
                })
            }
        }
        compose.onNodeWithText("Line 2").performTouchInput { longClick() }
        compose.onNodeWithText("Clip this line").performClick()
        compose.onNodeWithText("Line 2").performTouchInput { longClick() }
        compose.onNodeWithText("Clip the speaker’s whole turn").performClick()
        assertEquals(listOf(20_000L to 29_000L, 10_000L to 29_000L), clips)
        compose.onNodeWithText("Line 0").performTouchInput { longClick() }
        compose.onNodeWithText("Clip the speaker’s whole turn").assertDoesNotExist()
    }
}
