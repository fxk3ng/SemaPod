/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.screens.EpisodeSamples
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** S5-38: from the database to the list of a day, by tapping. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class ReleaseCalendarTest {
    @get:Rule val compose = createComposeRule()
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Application>(),
        SemaPodDatabase::class.java,
    ).allowMainThreadQueries().build()
    private val today: LocalDate = LocalDate.now()
    private val lastMonth: LocalDate = today.withDayOfMonth(1).minusMonths(1)

    @After
    fun close() = db.close()

    private fun release(show: String, titles: Map<String, LocalDate>) = runBlocking {
        val id = db.podcastDao()
            .insert(PodcastEntity(feedUrl = "https://$show.example/f", title = show, subscribedAtMs = 1))
        val episodes = titles.entries.map { (title, day) ->
            val noon = day.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val row = EpisodeSamples.row(0, title, show, 0.0, 30).episode
            IncomingEpisode(row.copy(stableId = title, guid = title, pubDateMs = noon), emptyList())
        }
        db.episodeDao().sync(id, episodes, 1)
    }

    private fun shows(text: String) = compose.waitUntil(WAIT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun spoken(day: LocalDate, episodes: String) =
        day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(Locale.US)) + ", " + episodes

    @Test
    fun aDayListsWhatAllPodcastsReleased() {
        release("Ridge", mapOf("Fog" to today, "Snow" to lastMonth.withDayOfMonth(3)))
        release("Bakery", mapOf("Rye" to today, "Yeast" to lastMonth.withDayOfMonth(9)))
        val viewModel = ReleaseCalendarViewModel(db)
        compose.setContent { ReleaseCalendarRoute(null, EpisodeActions(), viewModel = viewModel) }

        shows("Fog")
        shows("Rye")
        compose.onNodeWithText("2 episodes").assertExists()
        compose.onNodeWithContentDescription(spoken(today, "2 episodes")).assertIsSelected()
        compose.onNodeWithContentDescription("Next month").assertIsNotEnabled()

        compose.onNodeWithContentDescription("Previous month").performClick()
        shows("Yeast") // the month's latest, until a day is picked
        compose.onNodeWithText("Fog").assertDoesNotExist()
        compose.onNodeWithContentDescription("Previous month").assertIsNotEnabled()

        compose.onNodeWithContentDescription(spoken(lastMonth.withDayOfMonth(3), "1 episode")).performClick()
        shows("Snow")
        compose.onNodeWithText("Yeast").assertDoesNotExist()
        compose.onNodeWithContentDescription(spoken(lastMonth.withDayOfMonth(4), "0 episodes")).performClick()
        shows("Nothing was released on this day.")

        compose.onNodeWithText("Today").performClick()
        shows("Fog")
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
