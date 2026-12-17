/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.setup

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ModelState
import app.semapod.ai.fake.FakeSystemModels
import app.semapod.ui.settings.ModelRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/** S5-62: the first start's page and its downloads. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class SetupTest {
    @get:Rule val compose = createComposeRule()
    private val german = LanguageTag.of("de")
    private val english = LanguageTag.of("en")

    @Test
    fun thePhonesLanguageEnglishAndTheLibrarysAreAskedFor() {
        assertEquals(
            listOf("de", "fr", "en"),
            SetupViewModel.languages(listOf("fr"), Locale.GERMANY).map { it.value },
        )
        assertEquals(listOf("en"), SetupViewModel.languages(emptyList(), Locale.US).map { it.value })
    }

    @Test
    fun whatIsMissingIsSetUpInOneGoOrLater() {
        val calls = mutableListOf<String>()
        val state = SetupState(
            notifications = true,
            microphone = false,
            microphoneBlocked = false,
            models = listOf(ModelRow(german, ModelState.NEEDS_PERMISSION), ModelRow(null, ModelState.UNAVAILABLE)),
        )
        compose.setContent {
            SetupPage(state, { calls += "all" }, { calls += "notify" }, { calls += "mic" }, {}, { calls += "later" })
        }
        compose.onNodeWithText("Texts and answers: Gemini Nano").assertExists()
        compose.onNodeWithText("This phone has no Gemini Nano", substring = true).assertExists()
        compose.onNodeWithText("Allow").performClick()
        compose.onNodeWithText("Set up everything").performClick()
        compose.onNodeWithText("Later").performClick()
        assertEquals(listOf("mic", "all", "later"), calls)
    }

    @Test
    fun withEverythingThereOnlyDoneIsLeft() {
        val state = SetupState(
            notifications = true,
            microphone = true,
            microphoneBlocked = false,
            models = listOf(ModelRow(german, ModelState.READY), ModelRow(null, ModelState.READY)),
        )
        assertFalse(state.pending)
        var done = false
        compose.setContent { SetupPage(state, {}, {}, {}, {}, { done = true }) }
        compose.onNodeWithText("Set up everything").assertDoesNotExist()
        compose.onNodeWithText("This phone has no Gemini Nano", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Done").performClick()
        assertTrue(done)
    }

    @Test
    fun missingModelsAreFetchedAndAnArrivedLanguageCatchesUp() = runTest {
        val phone = FakeSystemModels(
            mapOf("de" to ModelState.READY, "en" to ModelState.DOWNLOADABLE, "text" to ModelState.DOWNLOADABLE),
        )
        var caughtUp = 0
        val fetcher = ModelFetcher(phone, { caughtUp++ }, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        fetcher.refresh(listOf(german, english))
        assertTrue(SetupState(true, true, false, fetcher.rows.value).pending)
        fetcher.fetchMissing()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("en", "text"), phone.fetched)
        assertTrue(fetcher.rows.value.all { it.state == ModelState.READY && it.progress == null })
        assertEquals(1, caughtUp) // the text model brings no transcripts
        fetcher.fetchMissing()
        testScheduler.advanceUntilIdle()
        assertEquals(2, phone.fetched.size)
    }
}
