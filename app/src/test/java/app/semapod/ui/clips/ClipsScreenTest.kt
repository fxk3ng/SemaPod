/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.clips

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.feature.clips.ClipFades
import app.semapod.feature.clips.ClipRange
import app.semapod.feature.clips.KeptClip
import app.semapod.sema.data.playback.ClipEntity
import app.semapod.sema.data.playback.ClipRow
import app.semapod.ui.links.LinkAnswer
import app.semapod.ui.links.LinkDialog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** S4-05: the clip library and the question a link asks. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, sdk = [35])
class ClipsScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun row(id: Long, title: String, tags: String = "", note: String = "", guid: String? = "g$id") = ClipRow(
        ClipEntity(id, 3, 754_000, 790_000, title, note, tags),
        episodeTitle = "Folge 12",
        podcastTitle = "Backstube",
        imageUrl = null,
        guid = guid,
        link = "https://a.example/12",
        audioUrl = null,
        durationMs = 1_800_000,
    )

    private val rows = listOf(row(1, "Mehl", "Brot,Korn"), row(2, "Ofen", note = "über Brot", guid = null))

    @Test
    fun wordsAndTagsFindClips() {
        fun found(q: String) = rows.matching(q).map { it.clip.title }
        assertEquals(listOf("Mehl", "Ofen"), found(" "))
        assertEquals(listOf("Mehl", "Ofen"), found("brot"))
        assertEquals(listOf("Mehl"), found("#Brot"))
        assertEquals(listOf("Ofen"), found("backstube über"))
        assertEquals(emptyList<String>(), found("mehl ofen"))
    }

    @Test
    fun aClipSurvivesTheDatabase() {
        val clip = KeptClip(5, ClipRange(1, 2), "A", "n", listOf("x", "y"), ClipFades(3, 4), true, true)
        assertEquals(clip, clip.entity(9, 7).kept())
        val start = ClipStart(1, 2, 3, null, 4)
        assertEquals(start, ClipStart.of(start.save()))
    }

    @Test
    fun theTextNamesTheMomentAndThePublishersPage() {
        assertEquals(
            "„Mehl“ · Folge 12 · Backstube\n12:34–13:10 (0:36)\nhttps://a.example/12",
            rows[0].caption(),
        )
    }

    @Test
    fun aRowOpensAndItsMenuAsksBeforeDeleting() {
        val did = mutableListOf<String>()
        compose.setContent {
            ClipsScreen(
                rows,
                ClipsActions(open = { did += "open ${it.clip.id}" }, delete = {
                    did +=
                        "delete ${it.clip.id}"
                }),
            )
        }
        compose.onNodeWithText("#Brot #Korn").assertIsDisplayed()
        compose.onNodeWithText("Mehl").performClick()
        // Without a guid there is no link to share.
        compose.onAllNodesWithContentDescription("More options").onLast().performClick()
        compose.onNodeWithText("Share SemaPod link").assertDoesNotExist()
        compose.onNodeWithText("Delete clip").performClick()
        assertEquals(listOf("open 1"), did)
        compose.onAllNodesWithText("Delete clip").onLast().performClick()
        assertEquals(listOf("open 1", "delete 2"), did)
    }

    @Test
    fun aLinkAsksBeforeItPlays() {
        val played = mutableListOf<Pair<Long, Long>>()
        compose.setContent { LinkDialog(LinkAnswer.Moment(3, 754_000), { id, at -> played += id to at }, {}) }
        compose.onNodeWithText("12:34", substring = true).assertIsDisplayed()
        assertEquals(emptyList<Pair<Long, Long>>(), played)
        compose.onNodeWithText("Play from there").performClick()
        assertEquals(listOf(3L to 754_000L), played)
    }
}
