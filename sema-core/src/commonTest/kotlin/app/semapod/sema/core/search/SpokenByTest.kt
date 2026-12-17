/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.search

import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenByTest {
    private val people = listOf("Anna Berg", "Max Weber", "Anna Lindt", "Jürgen von Thal")

    private fun parse(q: String) = SpokenBy.parse(q, people)

    @Test
    fun aKnownPersonAfterByOrVonLimitsTheSearch() {
        assertEquals(SpokenBy("sourdough", "Anna Berg"), parse("sourdough by Anna Berg"))
        assertEquals(SpokenBy("die Rente", "Max Weber"), parse("die Rente von weber "))
        assertEquals(SpokenBy("Klima", "Jürgen von Thal"), parse("Klima von jurgen von thal"))
    }

    @Test
    fun otherwiseTheWholeQueryIsTheTopic() {
        listOf("die Rolle von Europa", "Brot von Anna", "by Max Weber", "Max Weber", "").forEach {
            assertEquals(SpokenBy(it, null), parse(it)) // unknown, two Annas, no topic, no "by"
        }
    }
}
