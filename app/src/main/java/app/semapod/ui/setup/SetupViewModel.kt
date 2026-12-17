/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.ai.api.LanguageTag
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.ui.settings.ModelRow
import app.semapod.ui.settings.ModelsViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

/** S5-62: the first start's page: permissions and models in one go. */
@HiltViewModel
class SetupViewModel @Inject constructor(
    private val store: SetupStore,
    private val fetcher: ModelFetcher,
    private val db: SemaPodDatabase,
) : ViewModel() {
    val models: StateFlow<List<ModelRow>> = fetcher.rows

    /** Asks the phone again: a permission may have come, a model gone or come. */
    fun refresh(thenFetch: Boolean = false) {
        viewModelScope.launch {
            fetcher.refresh(languages(db.analysisOverviewDao().languages(), Locale.getDefault()))
            if (thenFetch) fetcher.fetchMissing()
        }
    }

    fun fetch(language: LanguageTag?) = fetcher.fetch(language)

    fun finish() = store.finish()

    companion object {
        /** The phone's language, the library's, and English, which many shows speak. */
        internal fun languages(feeds: List<String>, device: Locale): List<LanguageTag> =
            ModelsViewModel.languages(feeds + ENGLISH, device)

        private const val ENGLISH = "en"
    }
}
