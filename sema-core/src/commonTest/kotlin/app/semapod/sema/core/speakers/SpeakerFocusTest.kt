/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.sem.Utterance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeakerFocusTest {
    private fun u(id: String, fromS: Int, toS: Int) = Utterance(id, fromS * 1_000L, toS * 1_000L, "", 0, 0)

    /** Host, guest, host, guest, host: an interview. */
    private val interview =
        listOf(u("S1", 0, 60), u("S2", 60, 200), u("S1", 200, 230), u("S2", 230, 300), u("S1", 300, 360))

    @Test
    fun jumpsToEachTurnWithALeadInAndToTheEndAfterTheLast() {
        assertEquals(
            listOf(FocusSkip(0, 55_000), FocusSkip(200_400, 225_000), FocusSkip(300_400, null)),
            SpeakerFocus.skips(interview, setOf("S2")),
        )
    }

    @Test
    fun aSpeakerFromTheStartIsHeardFromTheStart() {
        assertEquals(FocusSkip(60_400, 195_000), SpeakerFocus.skips(interview, setOf("S1")).first())
    }

    @Test
    fun shortInterjectionsOfOthersStayAndTheirOwnFarFromATurnDoNotCount() {
        val turns = listOf(u("S2", 0, 60), u("S1", 60, 68), u("S2", 68, 120), u("S1", 120, 300), u("S2", 200, 201))
        assertEquals(listOf(FocusSkip(120_400, null)), SpeakerFocus.skips(turns, setOf("S2")))
    }

    @Test
    fun nobodyToFocusOnSkipsNothing() {
        assertTrue(SpeakerFocus.skips(interview, setOf("S9")).isEmpty())
        assertTrue(SpeakerFocus.skips(emptyList(), setOf("S1")).isEmpty())
    }

    @Test
    fun aPersonTheDiarizerSplitIsOneShare() {
        val shares = SpeakerFocus.shares(
            mapOf("S1" to 20_000L, "S2" to 50_000L, "S3" to 25_000L, "S4" to 5_000L),
            mapOf("S1" to "Anna Berg", "S3" to "Anna Berg", "S2" to "Max Weber"),
        )
        assertEquals(listOf("Max Weber", "Anna Berg", null), shares.map { it.name })
        assertEquals(listOf(.5f, .45f, .05f), shares.map { it.share })
        assertEquals(setOf("S1", "S3"), shares[1].ids)
        assertTrue(SpeakerFocus.shares(emptyMap(), emptyMap()).isEmpty())
    }
}
