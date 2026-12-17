/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.summary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TitleCleanerTest {
    @Test
    fun removesWrappingNoiseButKeepsTheTitle() {
        assertEquals("Sauerteig bei 24 °C", TitleCleaner.clean("  „Sauerteig bei 24 °C“. "))
        assertEquals("Why rye needs acid", TitleCleaner.clean("**Chapter 3: Why rye needs acid**"))
        assertEquals("Hydration and crumb", TitleCleaner.clean("Kapitel 12 – Hydration and crumb!"))
        assertEquals("L'eau et la farine", TitleCleaner.clean("Title: \"L'eau et la farine\""))
        assertEquals("Q&A: listener questions", TitleCleaner.clean("Q&A: listener questions"))
        assertNull(TitleCleaner.clean(" \"\" "))
        val long = TitleCleaner.clean(
            "A very long title that goes on and on about many different things in great detail forever",
        )!!
        assertEquals(
            true,
            long.length <= TitleCleaner.MAX_LENGTH + 1 && long.endsWith("…") && !long.contains("forever"),
        )
    }

    @Test
    fun chapterNumbersOfOtherLanguagesGoToo() {
        assertEquals("Le pont neuf", TitleCleaner.clean("Chapitre 2 : Le pont neuf"))
        assertEquals("Новый мост", TitleCleaner.clean("Глава 4. Новый мост"))
        assertEquals("新しい橋", TitleCleaner.clean("第3章：新しい橋"))
    }
}
