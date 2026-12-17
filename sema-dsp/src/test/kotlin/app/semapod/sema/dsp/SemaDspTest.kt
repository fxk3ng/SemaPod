/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import org.junit.Assert.assertEquals
import org.junit.Test

class SemaDspTest {
    @Test
    fun moduleIsWired() {
        assertEquals("sema-dsp", SemaDsp.MODULE)
    }
}
