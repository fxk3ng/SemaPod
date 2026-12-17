/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.fake

import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ModelProgress
import app.semapod.ai.api.ModelState
import app.semapod.ai.api.SystemModels
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** A phone's model service for tests: [speech] by language ("text" for the text model); a fetch installs. */
class FakeSystemModels(states: Map<String, ModelState>, private val failing: Set<String> = emptySet()) : SystemModels {
    private val states = states.toMutableMap()
    val fetched = mutableListOf<String>()

    override val speechLanguages = states.keys.filter { it != TEXT }.map(LanguageTag::of)

    override suspend fun speech(lang: LanguageTag) = states[lang.language] ?: ModelState.UNAVAILABLE

    override suspend fun text() = states[TEXT] ?: ModelState.UNAVAILABLE

    override fun fetchSpeech(lang: LanguageTag) = fetch(lang.language)

    override fun fetchText() = fetch(TEXT)

    private fun fetch(key: String): Flow<ModelProgress> = flow {
        fetched += key
        emit(ModelProgress.Running(0, null))
        emit(ModelProgress.Running(HALF, 2 * HALF))
        if (key in failing) {
            emit(ModelProgress.Failed("no network"))
        } else {
            states[key] = ModelState.READY
            emit(ModelProgress.Done)
        }
    }

    companion object {
        const val TEXT = "text"
        private const val HALF = 50_000_000L
    }
}
