/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.api

import kotlinx.coroutines.flow.Flow

/** Whether a model the system keeps can be used. */
enum class ModelState { READY, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE, NEEDS_PERMISSION }

/** How a download goes. [Running.totalBytes] is null until the system tells. */
sealed interface ModelProgress {
    data class Running(val doneBytes: Long, val totalBytes: Long?) : ModelProgress

    data object Done : ModelProgress

    data class Failed(val reason: String) : ModelProgress
}

/**
 * The models the operating system keeps for all apps (S4-10): a speech recogniser per language and the text model.
 * The app can ask for one and for its state; only the system deletes them, and it doesn't say how big they are.
 */
interface SystemModels {
    /**
     * Languages worth asking [speech] about (S5-46). The system has no list of its own, so this is every language its
     * recogniser might know; which of them this phone really has, only [speech] can tell.
     */
    val speechLanguages: List<LanguageTag>

    suspend fun speech(lang: LanguageTag): ModelState

    suspend fun text(): ModelState

    /** Ends after [ModelProgress.Done] or [ModelProgress.Failed]. */
    fun fetchSpeech(lang: LanguageTag): Flow<ModelProgress>

    fun fetchText(): Flow<ModelProgress>
}
