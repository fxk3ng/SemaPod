/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTypesTest {
    private val all = SearchType.entries.toSet()

    @Test
    fun togglingSwitchesOneType() {
        assertEquals(all - SearchType.DIRECTORY, all.toggled(SearchType.DIRECTORY))
        assertEquals(all, (all - SearchType.DIRECTORY).toggled(SearchType.DIRECTORY))
    }

    @Test
    fun turningOffTheLastTypeTurnsAllBackOn() {
        assertEquals(all, setOf(SearchType.EPISODES).toggled(SearchType.EPISODES))
    }
}
