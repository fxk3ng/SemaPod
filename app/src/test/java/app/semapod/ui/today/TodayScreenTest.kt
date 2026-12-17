/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.sema.core.listening.PlannedChapter
import app.semapod.sema.core.topics.ChapterRef
import app.semapod.sema.core.topics.Topic
import app.semapod.sema.data.people.NamedTalk
import app.semapod.sema.data.playback.PersonPlace
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** S4-08: the dashboard empty and filled. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class TodayScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun see(text: String) = compose.onNodeWithTag(TODAY).performScrollToNode(hasText(text, substring = true))

    @Test
    fun everyCardSaysWhatWillBeThere() {
        compose.setContent { TodayScreen(TodayState(loaded = true), TodayActions(), {}) }
        listOf(
            "once an episode you haven’t finished has chapters",
            "after the first episode",
            "will add up here",
            "will show up here",
            "once they are analysed",
            "will be grouped here",
            "on what you last heard",
            "No clips yet",
        ).forEach(::see)
    }

    @Test
    fun aChapterPlaysFromWhereItWasLeftAndSomebodyOpensTheirPage() {
        val played = mutableListOf<Pair<Long, Long>>()
        val opened = mutableListOf<Pair<Long, String>>()
        val state = TodayState(
            chapters = listOf(TodayChapter(PlannedChapter(7, "Warum Roggen?", 90_000, 690_000), "Backstube", null)),
            usualMs = 25 * 60_000L,
            people = listOf(HeardPerson("Ben Krug", "ben krug", 2, 3_600_000, page = 7)),
            loaded = true,
        )
        compose.setContent {
            TodayScreen(
                state,
                TodayActions({ id, at -> played += id to at }, { id, key -> opened += id to key }),
                {},
            )
        }
        see("You usually listen for 25 min")
        compose.onNodeWithText("Warum Roggen?").performClick()
        assertEquals(listOf(7L to 90_000L), played)
        see("Ben Krug")
        compose.onNodeWithText("Ben Krug").performClick()
        assertEquals(listOf(7L to "ben krug"), opened)
    }

    @Test
    fun aTopicOpensItsChaptersAndTheThreadGoesOn() {
        val played = mutableListOf<Pair<Long, Long>>()
        val state = TodayState(
            topics = listOf(
                Topic("Roggen · Teig", listOf(ChapterRef(1, "Warum Roggen?", 5), ChapterRef(2, "Teigruhe", 6))),
            ),
            thread = Thread(ChapterRef(1, "Warum Roggen?", 5), listOf(ChapterRef(3, "Roggen im Norden", 7))),
            shows = mapOf(2L to "Backstube"),
            loaded = true,
        )
        compose.setContent { TodayScreen(state, TodayActions({ id, at -> played += id to at }), {}) }
        see("You last heard “Warum Roggen?”")
        compose.onNodeWithText("Roggen im Norden").performClick()
        compose.onAllNodesWithText("Teigruhe").assertCountEquals(0)
        see("Roggen · Teig (2)")
        compose.onNodeWithText("Roggen · Teig (2)").performClick()
        see("Teigruhe")
        compose.onNodeWithText("Teigruhe").performClick()
        assertEquals(listOf(3L to 7L, 2L to 6L), played)
    }

    @Test
    fun theHistoryIsDeletedOnlyAfterAsking() {
        var forgot = 0
        compose.setContent { TodayScreen(TodayState(loaded = true), TodayActions(), { forgot++ }) }
        see("Delete listening history")
        compose.onNodeWithText("Delete listening history").performClick()
        assertEquals(0, forgot)
        compose.onNodeWithText("Forget").performClick()
        assertEquals(1, forgot)
    }

    @Test
    fun peopleAreCountedByEpisodeAndNumbersAreNobody() {
        val people = HeardPeople.of(
            listOf(
                NamedTalk(1, "Anna Berg", 50),
                NamedTalk(2, "Ben Krüger", 10),
                NamedTalk(3, "ben kruger", 10),
                NamedTalk(3, "Speaker 1", 900),
            ),
            listOf(PersonPlace(3, "ben kruger"), PersonPlace(2, "ben kruger")),
        )
        assertEquals(
            listOf(
                HeardPerson("Ben Krüger", "ben kruger", 2, 20, 3),
                HeardPerson("Anna Berg", "anna berg", 1, 50, null),
            ),
            people,
        )
    }
}
