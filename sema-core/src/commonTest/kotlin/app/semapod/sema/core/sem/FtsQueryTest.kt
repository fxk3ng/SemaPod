/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sem

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FtsQueryTest {
    @Test
    fun quotesEveryTermAndMakesTheLastAPrefix() {
        assertEquals(""""sourdough" "ferm*"""", FtsQuery.build("sourdough ferm"))
        assertEquals("\"café*\"", FtsQuery.build("  café "))
        assertEquals(""""Größe" "über*"""", FtsQuery.build("Größe-über"))
        assertEquals("\"日本語*\"", FtsQuery.build("日本語"))
    }

    @Test
    fun operatorsAndQuotesBecomePlainTerms() {
        assertEquals(""""OR" "NEAR" "sauce*"""", FtsQuery.build(""""OR NEAR -sauce"""))
        assertNull(FtsQuery.build("  ,;\"*  "))
        assertEquals(FtsQuery.MAX_TERMS, FtsQuery.build((1..40).joinToString(" ") { "w$it" })!!.split(' ').size)
    }
}
