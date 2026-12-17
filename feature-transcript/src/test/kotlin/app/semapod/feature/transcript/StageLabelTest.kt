/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import app.semapod.sema.core.pipeline.StageId
import org.junit.Assert.assertEquals
import org.junit.Test

class StageLabelTest {
    /** The table replaced an exhaustive `when`: a new stage without a label must fail here, not on screen. */
    @Test
    fun everyStageHasItsOwnLabel() {
        assertEquals(StageId.entries.size, StageId.entries.map(::stageLabel).distinct().size)
    }
}
