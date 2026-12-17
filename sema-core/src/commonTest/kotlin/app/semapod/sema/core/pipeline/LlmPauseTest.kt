/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import app.semapod.ai.api.AiUnavailableException.Reason
import app.semapod.ai.api.NoProviderException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** S2-14: only a model that is out for now pauses a stage; one that isn't there lets it end without. */
class LlmPauseTest {
    private fun noProvider(vararg reasons: Reason) =
        NoProviderException("llm", null, reasons.map { NoProviderException.Attempt("nano", it) })

    @Test
    fun busyQuotaAndHeatPause() {
        for (r in listOf(Reason.BUSY, Reason.QUOTA_EXHAUSTED, Reason.THERMAL)) {
            val p = assertFailsWith<PipelinePaused> { LlmPause.ifForNow(noProvider(Reason.NOT_INSTALLED, r)) }
            assertEquals(LlmPause.REASON, p.reason)
        }
    }

    @Test
    fun noModelOrNoAttemptDoesNotPause() {
        LlmPause.ifForNow(noProvider())
        LlmPause.ifForNow(noProvider(Reason.NOT_SUPPORTED, Reason.NOT_INSTALLED, Reason.LANGUAGE_UNSUPPORTED))
        LlmPause.ifForNow(noProvider(Reason.INPUT_TOO_LONG, Reason.INVALID_OUTPUT))
    }
}
