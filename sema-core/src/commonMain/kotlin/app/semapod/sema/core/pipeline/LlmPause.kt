/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import app.semapod.ai.api.AiUnavailableException.Reason
import app.semapod.ai.api.NoProviderException

/**
 * A model that is only unavailable for now must not end a stage as "no model on this phone" (S2-14): AICore refuses
 * apps in the background (BUSY), runs out of its battery quota or gets too hot. The stage pauses instead and
 * continues when the app is open again (`AnalysisScheduler.retryWaiting`) or after the worker's backoff; answers
 * already given come from the LLM cache.
 */
object LlmPause {
    const val REASON = "on-device AI busy or app in background"

    private val FOR_NOW = setOf(Reason.BUSY, Reason.QUOTA_EXHAUSTED, Reason.THERMAL)

    /** Throws [PipelinePaused] when any provider declined only for now; returns for a lasting "no model". */
    fun ifForNow(e: NoProviderException) {
        if (e.attempts.any { it.reason in FOR_NOW }) throw PipelinePaused(REASON)
    }
}
