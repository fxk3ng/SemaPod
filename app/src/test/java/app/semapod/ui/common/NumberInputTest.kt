/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** S1-25: custom skip lengths and sleep times are whole numbers inside their range. */
class NumberInputTest {
    @Test
    fun acceptsWholeNumbersInsideTheRange() {
        assertEquals(20, NumberInput.parse("20", 1..600))
        assertEquals(1, NumberInput.parse(" 1 ", 1..600))
        assertEquals(600, NumberInput.parse("600", 1..600))
    }

    @Test
    fun refusesEmptyZeroTooLargeAndText() {
        assertNull(NumberInput.parse("", 1..600))
        assertNull(NumberInput.parse("0", 1..600))
        assertNull(NumberInput.parse("601", 1..600))
        assertNull(NumberInput.parse("1.5", 1..600))
        assertNull(NumberInput.parse("abc", 1..600))
    }
}
