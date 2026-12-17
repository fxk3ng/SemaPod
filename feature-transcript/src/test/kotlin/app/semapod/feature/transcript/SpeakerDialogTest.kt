/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** S3-03d: one tap on a speaker's name, one tap to confirm or change it. */
@RunWith(RobolectricTestRunner::class)
class SpeakerDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private val edits = mutableListOf<Pair<String, SpeakerEdit>>()

    private val focused = mutableListOf<Set<String>?>()

    private fun show(decided: Set<String> = emptySet(), hearing: Set<String> = emptySet()) = compose.setContent {
        MaterialTheme {
            TranscriptScreen(
                data = TranscriptData(
                    lines = listOf(
                        TranscriptLine(0, 0, 4_000, "S1", "Willkommen."),
                        TranscriptLine(1, 5_000, 9_000, "S2", "Danke."),
                    ),
                    speakerLabels = mapOf("S1" to "Anna Berg"),
                    talkMs = mapOf("S1" to 180_000L, "S2" to 60_000L),
                    speakers = TranscriptSpeakers(
                        mapOf("S1" to SpeakerTag("Anna Berg", NameSource.VOICE, sure = false)),
                        decided,
                        listOf("Anna Berg", "Carl Dorn"),
                    ),
                    analysed = true,
                ),
                positionMs = 0,
                onSeek = {},
                onChaptersChange = {},
                onBack = {},
                onSpeakerEdit = { id, e -> edits += id to e },
                focus = SpeakerFocusControl(hearing) { focused += it?.ids },
            )
        }
    }

    @Test
    fun anUnsureNameAsksAndOneTapConfirms() {
        show()
        compose.onNodeWithText("Anna Berg?").performClick()
        compose.onNodeWithText("Recognised by their voice.").assertIsDisplayed()
        compose.onNodeWithText("Yes, this is Anna Berg").performClick()
        assertEquals(listOf<Any>("S1" to SpeakerEdit.Name("Anna Berg")), edits)
        compose.onNodeWithText("Is this Anna Berg?").assertDoesNotExist()
    }

    @Test
    fun anUnnamedSpeakerGetsANameFromTheEpisodesPeopleOrATypedOne() {
        show()
        compose.onNodeWithText("Speaker 2").performClick()
        compose.onNodeWithText("Who is Speaker 2?").assertIsDisplayed()
        compose.onNodeWithText("Carl Dorn").performClick()
        compose.onNodeWithText("Speaker 2").performClick()
        compose.onNodeWithTag("speaker_field").performTextInput(" Ida Jung ")
        compose.onNodeWithText("Save").performClick()
        assertEquals(
            listOf<Any>("S2" to SpeakerEdit.Name("Carl Dorn"), "S2" to SpeakerEdit.Name("Ida Jung")),
            edits,
        )
    }

    @Test
    fun aDecisionCanBeTakenBack() {
        show(decided = setOf("S1"))
        compose.onNodeWithText("Anna Berg?").performClick()
        compose.onNodeWithText("Yes, this is Anna Berg").assertDoesNotExist()
        compose.onNodeWithText("Let SemaPod decide").performClick()
        assertEquals(listOf<Any>("S1" to SpeakerEdit.Undo), edits)
    }

    /** S3-04: the rail shows who talks how much and picks whom to hear. */
    @Test
    fun theRailPicksOnePersonToHear() {
        show()
        compose.onNodeWithText("Speaker 2 · 25 %").performClick()
        compose.onNodeWithText("Anna Berg? · 75 %").performClick()
        assertEquals(listOf(setOf("S2"), setOf("S1")), focused)
        compose.onNodeWithText("Anna Berg?").performClick()
        compose.onNodeWithText("Talks for 3 min, 75 % of the conversation.").assertIsDisplayed()
    }

    @Test
    fun tappingThePersonHeardBringsEverybodyBack() {
        show(hearing = setOf("S2"))
        compose.onNodeWithTag("speaker_chip_S2").assertIsSelected().performClick()
        assertEquals(listOf<Set<String>?>(null), focused)
    }
}
