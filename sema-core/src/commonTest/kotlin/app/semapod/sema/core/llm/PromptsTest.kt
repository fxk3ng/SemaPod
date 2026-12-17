/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import app.semapod.ai.api.LanguageTag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PromptsTest {
    private val en = PromptTemplate("title", 1, "en", "You name chapters.", "Title in {{language}}:\n{{text}}")
    private val de = PromptTemplate("title", 1, "de", null, "Kapiteltitel:\n{{text}}")
    private val ptBr = PromptTemplate("title", 1, "pt-BR", null, "Título:\n{{text}}")

    @Test
    fun rendersOnceAndRejectsMissingValues() {
        assertEquals(setOf("language", "text"), en.variables)
        val r = en.render(mapOf("language" to "English", "text" to "he said {{language}} twice"))
        assertEquals("Title in English:\nhe said {{language}} twice", r.user)
        assertEquals("You name chapters.", r.system)
        assertFailsWith<IllegalArgumentException> { en.render(mapOf("text" to "x")) }
    }

    @Test
    fun libraryFallsBackFromRegionToLanguageToEnglish() {
        val lib = PromptLibrary(listOf(en, de, ptBr))
        assertEquals("de", lib.get("title", LanguageTag.of("de-AT")).lang)
        assertEquals("pt-BR", lib.get("title", LanguageTag.of("pt_br")).lang)
        assertEquals("en", lib.get("title", LanguageTag.of("pt-PT")).lang)
        assertEquals("en", lib.get("title", null).lang)
        assertFailsWith<IllegalArgumentException> { lib.get("summary", LanguageTag.of("de")) }
        assertFailsWith<IllegalArgumentException> { PromptLibrary(listOf(en, en)) }
    }
}
