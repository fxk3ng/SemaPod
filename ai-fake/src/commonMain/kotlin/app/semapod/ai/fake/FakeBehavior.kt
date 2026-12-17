/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.fake

import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.Support

/**
 * Knobs shared by all fakes, so router and pipeline tests can simulate any provider situation.
 * @param languages primary subtags served FULL; [degraded] ones DEGRADED; everything else NONE.
 *   Empty [languages] = language-agnostic provider (always FULL).
 * @param failWith thrown from every work call once [failAfter] calls (or ASR segments) succeeded.
 */
data class FakeBehavior(
    val id: String,
    val tier: ProviderTier = ProviderTier.BUNDLED_CPU,
    val languages: Set<String> = emptySet(),
    val degraded: Set<String> = emptySet(),
    val failWith: AiUnavailableException.Reason? = null,
    val failAfter: Int = 0,
) {
    fun support(lang: LanguageTag?): Support = when {
        languages.isEmpty() && degraded.isEmpty() -> Support.FULL
        lang == null -> Support.DEGRADED
        lang.language in languages -> Support.FULL
        lang.language in degraded -> Support.DEGRADED
        else -> Support.NONE
    }

    /** Throws the configured failure when the [done]-th unit of work is about to start. */
    fun check(done: Int) {
        val reason = failWith ?: return
        if (done >= failAfter) throw AiUnavailableException(reason, "fake $id: $reason after $done")
    }
}

internal class CallCounter {
    var count = 0
        private set

    fun next(): Int = count++
}
