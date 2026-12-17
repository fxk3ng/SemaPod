/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.setup

import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ModelProgress
import app.semapod.ai.api.ModelState
import app.semapod.ai.api.SystemModels
import app.semapod.analysis.RecognizerCatchUp
import app.semapod.ui.settings.ModelRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S5-62: the setup page's model downloads. They belong to the app, not the page: leaving the page doesn't stop
 * one. A speech language that arrives catches up the episodes that waited for it ([RecognizerCatchUp]).
 */
@Singleton
class ModelFetcher(
    private val models: SystemModels,
    private val catchUp: RecognizerCatchUp,
    private val scope: CoroutineScope,
) {
    @Inject
    constructor(models: SystemModels, catchUp: RecognizerCatchUp) :
        this(models, catchUp, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    private val current = MutableStateFlow<List<ModelRow>>(emptyList())

    /** The speech languages asked for, then the text model ([ModelRow.language] null). */
    val rows: StateFlow<List<ModelRow>> = current.asStateFlow()

    /** Asks the phone about [languages] and the text model; a row being downloaded stays as it is. */
    suspend fun refresh(languages: List<LanguageTag>) {
        val fresh = languages.map { ModelRow(it, models.speech(it)) } + ModelRow(null, models.text())
        current.update { old ->
            fresh.map { r -> old.find { it.language == r.language && it.progress != null } ?: r }
        }
    }

    /** Downloads every model that can be downloaded and isn't there or on its way. */
    fun fetchMissing() = current.value.filter { it.state == ModelState.DOWNLOADABLE }.forEach { fetch(it.language) }

    fun fetch(language: LanguageTag?) {
        if (current.value.any { it.language == language && it.progress != null }) return
        set(language) { it.copy(progress = ModelProgress.Running(0, null), failed = false) }
        scope.launch {
            val download = language?.let(models::fetchSpeech) ?: models.fetchText()
            download.collect { p ->
                set(language) {
                    when (p) {
                        is ModelProgress.Running -> it.copy(progress = p)
                        ModelProgress.Done -> it.copy(state = ModelState.READY, progress = null)
                        is ModelProgress.Failed -> it.copy(progress = null, failed = true)
                    }
                }
            }
            set(language) { it.copy(progress = null) }
            val ready = current.value.any { it.language == language && it.state == ModelState.READY }
            if (language != null && ready) catchUp.run()
        }
    }

    private fun set(language: LanguageTag?, change: (ModelRow) -> ModelRow) =
        current.update { rows -> rows.map { if (it.language == language) change(it) else it } }
}
