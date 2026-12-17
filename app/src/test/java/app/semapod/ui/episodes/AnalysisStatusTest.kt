/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.screens.EpisodeSamples
import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.data.sem.AnalysedEpisode
import app.semapod.ui.analysis.AnalysisActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S5-23: the analysis in the Episodes tab: the strip, the badge, the progress and the "Analysed" list. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class AnalysisStatusTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun activityPicksTheFurthestRunningJobAndCountsTheWaiting() {
        assertNull(AnalysisActivity.of(mapOf(1L to AnalysisState.Done, 2L to AnalysisState.Failed)))
        val a = AnalysisActivity.of(
            mapOf(
                1L to AnalysisState.Running(StageId.ASR, 0.2f),
                2L to AnalysisState.Running(StageId.ADS, 0.6f),
                3L to AnalysisState.Waiting,
                4L to AnalysisState.Waiting,
                5L to AnalysisState.Failed,
            ),
        )!!
        assertEquals(AnalysisActivity(2L, StageId.ADS, 0.6f, running = 2, waiting = 2, failed = 1), a)
        val waitingOnly = AnalysisActivity.of(mapOf(3L to AnalysisState.Waiting))!!
        assertEquals(null, waitingOnly.runningEpisodeId)
        assertEquals(1, waitingOnly.waiting)
    }

    @Test
    fun theStripNamesTheStageTheEpisodeAndTheWaitingAndOpensTheAnalysis() {
        var opened = 0
        compose.setContent {
            AnalysisStrip(
                AnalysisActivity(7L, StageId.ADS, 0.13f, running = 1, waiting = 4, failed = 0, title = "Folge 7"),
                onOpen = { opened++ },
            )
        }
        compose.onNodeWithText("Analysing: ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("13 % · 4 waiting", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Folge 7").assertIsDisplayed()
        compose.onNodeWithTag(STRIP_TAG).performClick()
        compose.onNodeWithText("Folge 7").performClick()
        assertEquals(2, opened)
    }

    @Test
    fun nothingRunningOrWaitingHidesTheStrip() {
        compose.setContent { AnalysisStrip(null, onOpen = {}) }
        compose.onNodeWithTag(STRIP_TAG).assertDoesNotExist()
    }

    @Test
    fun rowsShowWhatTheAnalysisFoundOrThatItFailed() {
        val rows = listOf(
            EpisodeSamples.row(1, "Mit Werbung", "Show", 1.0, 60),
            EpisodeSamples.row(2, "Nur Kapitel", "Show", 2.0, 60),
            EpisodeSamples.row(3, "Kaputt", "Show", 3.0, 60),
            EpisodeSamples.row(4, "Läuft", "Show", 4.0, 60),
        )
        val analysed = mapOf(
            1L to AnalysedEpisode(1, stages = 9, lastMs = 1, ads = 3, chapters = 5),
            2L to AnalysedEpisode(2, stages = 9, lastMs = 1, ads = 0, chapters = 1),
        )
        val states = mapOf(3L to AnalysisState.Failed, 4L to AnalysisState.Running(StageId.ASR, 0.5f))
        compose.setContent {
            EpisodesScreen(
                EpisodeFilter.ANALYSED,
                rows,
                playingEpisodeId = null,
                actions = EpisodeActions(analysisOf = { states[it] }, analysedOf = { analysed[it] }),
                onFilter = {},
            )
        }
        compose.onNodeWithText("3 ads").assertIsDisplayed()
        compose.onNodeWithText("1 chapter").assertIsDisplayed()
        compose.onNodeWithText("Analysis failed").assertIsDisplayed()
        compose.onNodeWithText("Analysing: ", substring = true).assertIsDisplayed()
    }
}
