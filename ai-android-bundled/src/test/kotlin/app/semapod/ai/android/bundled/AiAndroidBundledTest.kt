/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import org.junit.Assert.assertEquals
import org.junit.Test

class AiAndroidBundledTest {
    @Test
    fun moduleIsWired() {
        assertEquals("ai-android-bundled", AiAndroidBundled.MODULE)
    }
}
