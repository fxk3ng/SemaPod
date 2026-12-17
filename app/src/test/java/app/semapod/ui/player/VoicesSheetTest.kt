/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import app.semapod.player.playback.PlayerUiState
import app.semapod.sema.data.playback.SpeakerSoundEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** S3-07: lanes, loudness before and after, A/B, and a sound per speaker. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class VoicesSheetTest {
    @get:Rule val compose = createComposeRule()

    private var original: Boolean? = null
    private var soughtMs = -1L
    private var saved: SpeakerSoundEntity? = null

    private val anna =
        VoiceLane("S1", "Anna Berg", listOf(0L..400_000L), -18.0, -16.0, SpeakerSoundEntity(3, "Anna Berg"))
    private val second =
        VoiceLane("S2", null, listOf(400_000L..1_000_000L), -27.9, -16.0, SpeakerSoundEntity(3, "#7/S2"))

    private fun show() = compose.setContent {
        MaterialTheme {
            VoicesContent(
                PlayerUiState(episodeId = 7, positionMs = 10_000, durationMs = 1_000_000),
                listOf(anna, second),
                PlayerActions(setOriginal = { original = it }, seekTo = { soughtMs = it }),
                onSave = { saved = it },
            )
        }
    }

    @Test
    fun everySpeakerShowsTheirLoudnessBeforeAndAfter() {
        show()
        val f = { v: Float -> "%.1f".format(Locale.getDefault(), v).replace('-', '−') }
        compose.onNodeWithText("Anna Berg").assertExists()
        compose.onNodeWithText("Speaker 2").assertExists()
        compose.onNodeWithText("${f(-27.9f)} → ${f(-16f)} LUFS").assertExists()
    }

    @Test
    fun theSwitchPlaysTheOriginal() {
        show()
        compose.onNodeWithText("Processed").assertIsSelected()
        compose.onNodeWithText("Original").performClick()
        assertEquals(true, original)
    }

    @Test
    fun aTapOnALaneGoesThere() {
        show()
        compose.onAllNodesWithTag("lane").onFirst().performTouchInput { click(centerRight.copy(x = width * 0.75f)) }
        assertTrue("$soughtMs", soughtMs in 740_000L..760_000L)
    }

    @Test
    fun aPresetIsSavedForTheSpeaker() {
        show()
        compose.onNodeWithContentDescription("Adjust Speaker 2").performClick()
        compose.onNodeWithText("Bad microphone").performScrollTo().performClick()
        assertEquals(VoicePreset.REMOTE_MIC.on(second.sound), saved)
        compose.onNodeWithText("Holds for this episode", substring = true).assertExists()
    }

    @Test
    fun withoutRecognitionTheSheetSaysWhyAndOffersTheSwitch() {
        var on: Boolean? = null
        compose.setContent {
            MaterialTheme {
                VoicesContent(
                    PlayerUiState(episodeId = 7, durationMs = 1_000_000),
                    emptyList(),
                    PlayerActions(),
                    onSave = {},
                    recognising = false,
                    onRecognise = { on = it },
                )
            }
        }
        compose.onNodeWithText("Speakers appear here", substring = true).assertExists()
        compose.onNodeWithText("Recognise speakers").performClick()
        assertEquals(true, on)
    }

    @Test
    fun withRecognitionAnEpisodeWithoutSpeakersSaysTheyComeWithTheAnalysis() {
        compose.setContent {
            MaterialTheme {
                VoicesContent(PlayerUiState(episodeId = 7), emptyList(), PlayerActions(), onSave = {
                }, recognising = true)
            }
        }
        compose.onNodeWithText("once its analysis has told them apart", substring = true).assertExists()
        compose.onNodeWithText("Recognise speakers").assertDoesNotExist()
    }
}
