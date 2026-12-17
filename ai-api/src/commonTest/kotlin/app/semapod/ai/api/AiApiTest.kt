/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AiApiTest {
    @Test
    fun contractVersionIsThreeAfterTheSpeechEnhancerOfS306a() {
        assertEquals(3, AiApi.CONTRACT_VERSION)
    }

    @Test
    fun languageTagsAreNormalised() {
        assertEquals("pt-BR", LanguageTag.of("pt_br").value)
        assertEquals("de", LanguageTag.of(" DE ").value)
        assertEquals("zh-Hant-TW", LanguageTag.of("zh-Hant-tw").value)
        assertEquals("pt", LanguageTag.of("pt-BR").language)
        assertFailsWith<IllegalArgumentException> { LanguageTag.of("  ") }
    }

    @Test
    fun valueTypesRejectInvalidSpans() {
        assertFailsWith<IllegalArgumentException> { TimeRange(10, 5) }
        assertFailsWith<IllegalArgumentException> { Word("x", 10, 5, 1f) }
        assertFailsWith<IllegalArgumentException> { Word("x", 0, 5, 1.5f) }
        assertEquals(true, TimeRange(0, 10).overlaps(TimeRange(9, 20)))
        assertEquals(false, TimeRange(0, 10).overlaps(TimeRange(10, 20)))
    }
}
