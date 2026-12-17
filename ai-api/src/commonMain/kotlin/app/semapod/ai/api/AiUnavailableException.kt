/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.api

/** A provider can't serve this request right now. The router falls back; see [Reason] for cool-downs. */
class AiUnavailableException(val reason: Reason, message: String? = null, cause: Throwable? = null) :
    Exception(message ?: reason.name, cause) {
    enum class Reason {
        /** Device or OS can't run this provider at all (no AICore, no NPU, ...). Skipped for the session. */
        NOT_SUPPORTED,

        /** Model not downloaded yet. Skipped for this call; a download may be scheduled separately. */
        NOT_INSTALLED,

        /** This language isn't served. Skipped for this call only, other languages may work. */
        LANGUAGE_UNSUPPORTED,

        /** Input exceeds this provider's context; another provider may have a larger one. */
        INPUT_TOO_LONG,

        /** OS quota hit (AICore PER_APP_BATTERY_USE_QUOTA_EXCEEDED, ...). Cooled down for a long time. */
        QUOTA_EXHAUSTED,

        /** Device too hot for this provider. Cooled down briefly. */
        THERMAL,

        /** Temporarily busy (another app holds the model, foreground-only API in background, ...). */
        BUSY,

        /** Answers didn't follow the requested format even after repair and retries; a stronger model may. */
        INVALID_OUTPUT,
    }
}

/** No provider could serve the task. [attempts] lists what was tried and why each one declined. */
class NoProviderException(val task: String, val lang: LanguageTag?, val attempts: List<Attempt>) :
    Exception(
        "no provider for $task (lang=$lang); tried ${attempts.joinToString {
            "${it.providerId}: ${it.reason}"
        }}",
    ) {
    data class Attempt(val providerId: String, val reason: AiUnavailableException.Reason)
}
