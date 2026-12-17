/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.speakers

import org.junit.Assert.assertEquals
import org.junit.Test

class FeatureSpeakersTest {
    @Test
    fun moduleIsWired() {
        assertEquals("feature-speakers", FeatureSpeakers.MODULE)
    }
}
