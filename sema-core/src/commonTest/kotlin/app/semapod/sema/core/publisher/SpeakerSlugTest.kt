/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeakerSlugTest {
    @Test
    fun slugsAreLowerCaseIds() {
        assertTrue(SpeakerSlug.isSlug("anna-berg"))
        assertTrue(SpeakerSlug.isSlug("annaberg"))
        assertTrue(SpeakerSlug.isSlug("anna_berg.2"))
        assertFalse(SpeakerSlug.isSlug("Anna Berg"))
        assertFalse(SpeakerSlug.isSlug("Anna"))
        assertFalse(SpeakerSlug.isSlug("42"))
        assertFalse(SpeakerSlug.isSlug("anna berg"))
    }

    @Test
    fun aSlugFindsThePersonItStandsFor() {
        val cast = listOf("Anna Berg", "Jörg Öhler")
        assertEquals("Anna Berg", SpeakerSlug.name("annaberg", cast))
        assertEquals("Anna Berg", SpeakerSlug.name("anna-berg", cast))
        assertEquals("Jörg Öhler", SpeakerSlug.name("joerg-oehler", cast))
        assertEquals("Jörg Öhler", SpeakerSlug.name("jorgohler", cast))
    }

    @Test
    fun withoutAMatchTheSlugsPartsAreCapitalised() {
        assertEquals("Jonas Roth", SpeakerSlug.name("jonas-roth", listOf("Anna Berg")))
        assertEquals("Jonasroth", SpeakerSlug.name("jonasroth"))
        assertEquals("Anna Berg", SpeakerSlug.name("Anna Berg"))
    }

    @Test
    fun shownLabelsAreNamesNotSlugs() {
        assertEquals("Anna Berg", SpeakerLabel.shown("pub:anna-berg", null))
        assertEquals("Anna Berg", SpeakerLabel.shown("pub:anna-berg", "anna-berg"))
        assertEquals("Anna Berg", SpeakerLabel.shown("S1", "Anna Berg"))
        assertEquals(null, SpeakerLabel.shown("pub:Speaker 0", null))
    }
}
