/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.gestures

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.screens.EpisodeSamples
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.data.download.DownloadState
import app.semapod.ui.episodes.EpisodeActions
import app.semapod.ui.episodes.SwipeChoice
import app.semapod.ui.player.ChapterJump
import app.semapod.ui.player.MiniSwipe
import app.semapod.ui.player.PullDown
import app.semapod.ui.settings.GesturesSection
import app.semapod.ui.theme.Interaction
import app.semapod.ui.theme.InteractionStore
import app.semapod.ui.theme.RowSwipe
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S5-24: the gesture settings, what each gesture decides, and the settings page. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class GesturesTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun settingsAreKeptBetweenLaunches() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        InteractionStore(context).update {
            it.copy(animations = false, doubleTapSeek = false, swipeLeft = RowSwipe.DOWNLOAD)
        }
        val again = InteractionStore(context).interaction.value
        assertEquals(Interaction(animations = false, doubleTapSeek = false, swipeLeft = RowSwipe.DOWNLOAD), again)
    }

    @Test
    fun rowSwipesSayWhatTheyWillDoAndDoIt() {
        val calls = mutableListOf<String>()
        val actions = EpisodeActions(
            setFavorite = { id, on -> calls += "fav $id $on" },
            download = { calls += "download $it" },
            deleteDownload = { calls += "delete $it" },
            setPlayed = { id, on -> calls += "played $id $on" },
        )
        val plain = EpisodeSamples.row(1, "A", "S", 1.0, 30)
        val done = EpisodeSamples.row(2, "B", "S", 1.0, 30, download = DownloadState.DONE, favorite = true)
        assertNull(SwipeChoice.of(RowSwipe.OFF, plain))
        SwipeChoice.of(RowSwipe.TOGGLE_FAVORITE, plain)!!.run(actions, plain)
        SwipeChoice.of(RowSwipe.TOGGLE_FAVORITE, done)!!.run(actions, done)
        SwipeChoice.of(RowSwipe.DOWNLOAD, plain)!!.run(actions, plain)
        SwipeChoice.of(RowSwipe.DOWNLOAD, done)!!.run(actions, done)
        SwipeChoice.of(RowSwipe.TOGGLE_PLAYED, plain)!!.run(actions, plain)
        assertEquals(listOf("fav 1 true", "fav 2 false", "download 1", "delete 2", "played 1 true"), calls)
        val noAudio = plain.copy(episode = plain.episode.copy(enclosureUrl = null))
        assertNull("nothing to queue", SwipeChoice.of(RowSwipe.PLAY_NEXT, noAudio))
        assertNull("nothing to download", SwipeChoice.of(RowSwipe.DOWNLOAD, noAudio))
    }

    @Test
    fun miniPlayerDragsAreReadByTheirMainDirection() {
        assertEquals(MiniSwipe.UP, MiniSwipe.of(Offset(10f, -80f), THRESHOLD))
        assertEquals(MiniSwipe.LEFT, MiniSwipe.of(Offset(-80f, 20f), THRESHOLD))
        assertEquals(MiniSwipe.RIGHT, MiniSwipe.of(Offset(80f, -30f), THRESHOLD))
        assertNull("too short", MiniSwipe.of(Offset(30f, -30f), THRESHOLD))
        assertNull("down is nothing", MiniSwipe.of(Offset(0f, 200f), THRESHOLD))
    }

    @Test
    fun chapterJumpsRestartOrGoBackAndForward() {
        val chapters = listOf(0L, 60_000L, 120_000L).map { Chapter(it, null, "c$it", ChapterSource.PUBLISHER) }
        assertEquals(60_000L, ChapterJump.previous(chapters, 70_000))
        assertEquals(0L, ChapterJump.previous(chapters, 61_000))
        assertEquals(120_000L, ChapterJump.next(chapters, 70_000))
        assertNull("after the last", ChapterJump.next(chapters, 130_000))
    }

    @Test
    fun aPullPastTheMarkOrAFlingClosesTheRestSpringsBack() = runTest {
        val pull = PullDown(closeAtPx = 100f, flingPx = 1_000f)
        assertEquals("never above the top", 0f, pull.drag(-30f))
        pull.drag(60f)
        assertFalse(pull.release(velocity = 0f, animateBack = false))
        assertEquals(0f, pull.offset)
        pull.drag(150f)
        assertTrue(pull.release(velocity = 0f, animateBack = false))
        val flung = PullDown(closeAtPx = 100f, flingPx = 1_000f)
        flung.drag(20f)
        assertTrue(flung.release(velocity = 2_000f, animateBack = false))
        // The list's leftover pull at its top moves the player; a push up first takes the pull back.
        val list = PullDown(closeAtPx = 100f, flingPx = 1_000f)
        list.connection.onPostScroll(Offset.Zero, Offset(0f, 40f), NestedScrollSource.UserInput)
        assertEquals(40f, list.offset)
        assertEquals(Offset(0f, -40f), list.connection.onPreScroll(Offset(0f, -70f), NestedScrollSource.UserInput))
        assertEquals(0f, list.offset)
    }

    @Test
    fun theSettingsPageSwitchesAndChoosesSwipes() {
        var now = Interaction()
        compose.setContent { GesturesSection(now, onChange = { now = it(now) }) }
        compose.onNodeWithText("Animations").performClick()
        assertFalse(now.animations)
        compose.onNodeWithText("Swipe an episode to the left").performClick()
        compose.onNodeWithText("Favorite / unfavorite").assertIsDisplayed().performClick()
        assertEquals(RowSwipe.TOGGLE_FAVORITE, now.swipeLeft)
    }

    private companion object {
        const val THRESHOLD = 48f
    }
}
