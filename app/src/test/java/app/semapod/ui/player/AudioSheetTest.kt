/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.semapod.player.playback.PlayerUiState
import app.semapod.player.playback.VoiceMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S3-06 in the audio sheet: what the tiers offer, and what needs the analysis. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class AudioSheetTest {
    @get:Rule val compose = createComposeRule()

    private var chosen: VoiceMode? = null

    private fun show(mode: VoiceMode, ready: AnalysisReady) = compose.setContent {
        MaterialTheme {
            AudioSheetContent(PlayerUiState(voiceMode = mode), ready, PlayerActions(setVoiceMode = { chosen = it }))
        }
    }

    @Test
    fun everyVoiceCanBeChosen() {
        show(VoiceMode.BOOST, AnalysisReady(music = true))
        compose.onNodeWithText("Boost").performScrollTo().assertIsSelected()
        compose.onNodeWithText("Night").performClick()
        assertEquals(VoiceMode.NIGHT, chosen)
        compose.onNodeWithText("Quieter music").performScrollTo().assertIsEnabled()
    }

    @Test
    fun musicWaitsForTheAnalysisTheVoiceDoesNot() {
        show(VoiceMode.NATURAL, AnalysisReady())
        compose.onNodeWithText("Night").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Quieter music").performScrollTo().assertIsNotEnabled()
    }
}
