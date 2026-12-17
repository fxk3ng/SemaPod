/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NameSpotterTest {
    private fun keys(spotter: NameSpotter, text: String) = spotter.heard(NameSpotter.tokens(text)).map { it.key }

    @Test
    fun fullNamesFirstAndLastNamesAndTheRecognisersSpelling() {
        val s = NameSpotter(listOf("Milena Preradović", "Jan A. Korn"), show = null)
        assertEquals(listOf("milena preradovic"), keys(s, "Hier ist Milena Preradovic."))
        assertEquals(listOf("milena preradovic"), keys(s, "Danke, Milena!"))
        assertEquals(listOf("milena preradovic"), keys(s, "Frau Preradowic sagt"))
        assertEquals(listOf("jan a. korn"), keys(s, "Und Korn meint"))
    }

    @Test
    fun aSharedFirstNameOrAWordOfTheShowsTitleIsNobody() {
        val s = NameSpotter(listOf("Philipp Glöckler", "Philipp Klöckner", "Gustav Holm"), show = "Holm ruft an")
        assertEquals(emptyList(), keys(s, "Philipp, was meinst du? Willkommen bei Holm ruft an"))
        assertEquals(listOf("philipp glockler", "gustav holm"), keys(s, "Philipp Glöckler und Gustav Holm"))
    }

    @Test
    fun closeAllowsOneLetterFromFiveAndTwoFromEight() {
        assertTrue(NameSpotter.close("gustavs", "gustav"))
        assertFalse(NameSpotter.close("anna", "anne"))
        assertTrue(NameSpotter.close("preradowitsch", "preradovitch"))
        assertFalse(NameSpotter.close("sommer", "summen"))
    }
}
