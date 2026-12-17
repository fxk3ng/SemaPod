/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.people

import org.junit.Assert.assertEquals
import org.junit.Test

class FeaturePeopleTest {
    @Test
    fun moduleIsWired() {
        assertEquals("feature-people", FeaturePeople.MODULE)
    }
}
