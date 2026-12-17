/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ModelProgress
import app.semapod.ai.api.ModelState
import app.semapod.ai.api.SystemModels
import app.semapod.player.playback.StreamCache
import app.semapod.sema.data.SemaPodDatabase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.inject.Inject

/** One model of the system's: [language] is null for the text model. */
data class ModelRow(
    val language: LanguageTag?,
    val state: ModelState,
    val progress: ModelProgress.Running? = null,
    val failed: Boolean = false,
)

/** What SemaPod takes up. */
data class StorageUse(val audio: Long = 0, val streams: Long = 0, val library: Long = 0, val app: Long = 0) {
    val total: Long get() = audio + streams + library + app
}

data class ModelsState(
    val models: List<ModelRow> = emptyList(),
    val storage: StorageUse? = null,
    /** S5-46: the other languages this phone can recognise, once asked for; null before. */
    val others: List<ModelRow>? = null,
    val looking: Boolean = false,
)

/** Settings → Models & storage (S4-10). */
@HiltViewModel
class ModelsViewModel @Inject constructor(
    private val db: SemaPodDatabase,
    private val models: SystemModels,
    private val streams: StreamCache,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val current = MutableStateFlow(ModelsState())
    val state: StateFlow<ModelsState> = current.asStateFlow()

    /** Asks the system again: a model may have come or gone, the permission may have been given. */
    fun refresh() {
        viewModelScope.launch { current.update { it.copy(storage = storage()) } }
        viewModelScope.launch {
            val rows = languages(db.analysisOverviewDao().languages(), Locale.getDefault())
                .map { ModelRow(it, models.speech(it)) } + ModelRow(null, models.text())
            // A download started here goes on being shown.
            current.update { old ->
                old.copy(
                    models = rows.map { r ->
                        old.models.find { it.language == r.language && it.progress != null }
                            ?: r
                    },
                )
            }
        }
    }

    /** S5-46: asks the phone about every language its recogniser might know; what it has appears as it answers. */
    fun lookForOthers() {
        if (current.value.looking) return
        current.update { it.copy(looking = true, others = it.others.orEmpty()) }
        viewModelScope.launch {
            val shown = current.value.run { models + others.orEmpty() }.mapNotNull { it.language?.language }.toSet()
            models.speechLanguages.filter { it.language !in shown }.forEach { lang ->
                val state = models.speech(lang)
                if (state != ModelState.UNAVAILABLE) {
                    current.update { it.copy(others = it.others.orEmpty() + ModelRow(lang, state)) }
                }
            }
            current.update { it.copy(looking = false) }
        }
    }

    fun fetch(language: LanguageTag?) {
        if (current.value.run {
                models + others.orEmpty()
            }.any { it.language == language && it.progress != null }
        ) {
            return
        }
        set(language) { it.copy(progress = ModelProgress.Running(0, null), failed = false) }
        val download: Flow<ModelProgress> = language?.let(models::fetchSpeech) ?: models.fetchText()
        viewModelScope.launch {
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
        }
    }

    /** The queue stays, the episode that plays with it; the rest is fetched again when it is played again. */
    fun clearStreams() {
        viewModelScope.launch {
            val queue = db.playbackDao().queueIds()
            withContext(Dispatchers.IO) { streams.clear(keep = queue) }
            val now = storage()
            current.update { it.copy(storage = now) }
        }
    }

    private fun set(language: LanguageTag?, change: (ModelRow) -> ModelRow) = current.update { s ->
        fun List<ModelRow>.changed() = map { if (it.language == language) change(it) else it }
        s.copy(models = s.models.changed(), others = s.others?.changed())
    }

    private suspend fun storage(): StorageUse {
        val audio = db.downloadDao().observeStoredBytes().first()
        return withContext(Dispatchers.IO) {
            val database = context.getDatabasePath(SemaPodDatabase.FILE_NAME)
            StorageUse(
                audio = audio,
                streams = streams.bytes,
                library = listOf("", "-wal", "-shm").sumOf { File(database.path + it).length() },
                app = File(context.applicationInfo.sourceDir).length(),
            )
        }
    }

    companion object {
        /** The phone's language and the library's, one each: the recogniser picks the region. */
        internal fun languages(feeds: List<String>, device: Locale): List<LanguageTag> =
            (listOf(device.toLanguageTag()) + feeds)
                .mapNotNull { tag -> Locale.forLanguageTag(tag.trim().replace('_', '-')).language.ifEmpty { null } }
                .distinct().take(MAX_LANGUAGES).map(LanguageTag::of)

        private const val MAX_LANGUAGES = 8
    }
}
