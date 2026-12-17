/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import org.junit.Assert.assertEquals
import org.junit.Test

class YamnetThreadsTest {
    @Test
    fun moreInterpretersInTheForegroundNeverMoreThanHalfTheCores() {
        assertEquals(4, YamnetTagger.workersFor(foreground = true, cores = 8))
        assertEquals(2, YamnetTagger.workersFor(foreground = false, cores = 8))
        assertEquals(2, YamnetTagger.workersFor(foreground = true, cores = 4))
        assertEquals(1, YamnetTagger.workersFor(foreground = false, cores = 1))
    }
}
