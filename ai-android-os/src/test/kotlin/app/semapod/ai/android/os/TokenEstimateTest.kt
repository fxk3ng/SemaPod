/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.os

import org.junit.Assert.assertEquals
import org.junit.Test

/** S5-47: a text in another script needs more tokens than its length suggests. */
class TokenEstimateTest {
    @Test
    fun scriptsCountDifferently() {
        assertEquals(0, MlKitPromptLlm.estimate(""))
        assertEquals(4, MlKitPromptLlm.estimate("Grüße euch"))
        assertEquals(6, MlKitPromptLlm.estimate("новый мост".filter { it != ' ' }))
        assertEquals(4, MlKitPromptLlm.estimate("新しい橋"))
    }
}
