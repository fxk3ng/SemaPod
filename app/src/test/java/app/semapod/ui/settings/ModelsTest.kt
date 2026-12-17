/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ModelProgress
import app.semapod.ai.api.ModelState
import app.semapod.ai.fake.FakeSystemModels
import app.semapod.player.playback.StreamCache
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale

/** S4-10: the models page against a phone that has some models and can get others. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class ModelsTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val db = Room.inMemoryDatabaseBuilder(context, SemaPodDatabase::class.java).allowMainThreadQueries().build()
    private val german = LanguageTag.of("de")

    @After
    fun close() = db.close()

    @Test
    fun languagesAreThePhonesAndTheLibrarysOnce() {
        assertEquals(
            listOf("de", "en", "fr"),
            ModelsViewModel.languages(listOf("en-US", "de_DE", "en", "fr", "?"), Locale.GERMANY).map { it.value },
        )
    }

    @Test
    fun aMissingLanguageIsDownloadedAndAFailureSaysSo() {
        runBlocking {
            db.podcastDao().insert(
                PodcastEntity(feedUrl = "https://a.example/f", title = "A", language = "de", subscribedAtMs = 1),
            )
        }
        val phone = FakeSystemModels(
            mapOf("en" to ModelState.READY, "de" to ModelState.DOWNLOADABLE, "text" to ModelState.DOWNLOADABLE),
            failing = setOf("text"),
        )
        val vm = ModelsViewModel(db, phone, StreamCache(context), context)
        compose.setContent { Column { ModelsRoute(viewModel = vm) } }
        // The view model's coroutines run on the main looper, which waitUntil doesn't drive.
        fun until(what: (ModelsState) -> Boolean) = compose.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            what(vm.state.value)
        }

        until { it.models.size == 3 && it.storage != null }
        compose.onAllNodesWithText("Download").assertCountEquals(2)
        vm.fetch(german)
        until { s -> s.models.first { it.language == german }.state == ModelState.READY }
        vm.fetch(null)
        until { s -> s.models.last().failed }
        compose.onNodeWithText("The download failed. Are you online?").assertExists()
        compose.onAllNodesWithText("Download").assertCountEquals(1) // to try again
        assertEquals(listOf("de", "text"), phone.fetched)
        assertTrue(vm.state.value.storage!!.total >= 0)
    }

    /** S5-46: what neither the phone nor the library speaks can be downloaded too, if the phone knows it. */
    @Test
    fun everyOtherLanguageThePhoneKnowsIsOfferedOnRequest() {
        val phone = FakeSystemModels(
            mapOf(
                "en" to ModelState.READY,
                "ja" to ModelState.DOWNLOADABLE,
                "da" to ModelState.READY,
                "cy" to ModelState.UNAVAILABLE,
                "text" to ModelState.READY,
            ),
        )
        val vm = ModelsViewModel(db, phone, StreamCache(context), context)
        compose.setContent { Column { ModelsRoute(viewModel = vm) } }
        fun until(what: (ModelsState) -> Boolean) = compose.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            what(vm.state.value)
        }
        until { it.models.size == 2 && it.storage != null }
        compose.onNodeWithText("Transcription: Japanese").assertDoesNotExist()
        compose.onNodeWithText("More languages").performClick()
        until { it.others?.size == 2 && !it.looking }
        compose.onNodeWithText("Transcription: Danish").assertExists()
        compose.onNodeWithText("Transcription: Welsh").assertDoesNotExist()
        compose.onNodeWithText("Download").performClick()
        until { s -> s.others!!.first { it.language?.language == "ja" }.state == ModelState.READY }
        assertEquals(listOf("ja"), phone.fetched)
    }

    @Test
    fun progressAndPermissionAreTold() {
        val asked = mutableListOf<LanguageTag?>()
        val rows = listOf(
            ModelRow(german, ModelState.DOWNLOADABLE, ModelProgress.Running(50_000_000, 100_000_000)),
            ModelRow(LanguageTag.of("fr"), ModelState.NEEDS_PERMISSION),
            ModelRow(null, ModelState.DOWNLOADABLE),
        )
        compose.setContent { Column { ModelsSection(ModelsState(rows), { asked += it }, {}) } }
        compose.onNodeWithText("Downloading: 50 MB of 100 MB").assertExists()
        compose.onNodeWithText("Needs the speech recognition permission", substring = true).assertExists()
        compose.onNodeWithText("Download").performClick()
        assertEquals(listOf<LanguageTag?>(null), asked)
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
