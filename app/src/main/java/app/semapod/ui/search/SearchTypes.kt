/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.content.edit
import app.semapod.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** What the Search tab looks through; each is a toggle chip. A type that's off isn't searched at all. */
enum class SearchType(@StringRes val label: Int) {
    PODCASTS(R.string.search_type_podcasts),
    EPISODES(R.string.search_type_episodes),
    TRANSCRIPTS(R.string.search_type_transcripts),

    /** The only type that sends anything off the phone (the search text, rule 1). */
    DIRECTORY(R.string.search_type_directory),
}

/** Turning off the last type turns everything back on: an empty search would only confuse. */
fun Set<SearchType>.toggled(type: SearchType): Set<SearchType> =
    (if (type in this) this - type else this + type).ifEmpty { SearchType.entries.toSet() }

@Singleton
class SearchTypesStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        prefs.getStringSet(KEY_TYPES, null)
            ?.mapNotNull { name -> SearchType.entries.firstOrNull { it.name == name } }
            ?.toSet()?.takeIf { it.isNotEmpty() }
            ?: SearchType.entries.toSet(),
    )
    val types: StateFlow<Set<SearchType>> = state.asStateFlow()

    fun toggle(type: SearchType) {
        val next = state.value.toggled(type)
        state.value = next
        prefs.edit { putStringSet(KEY_TYPES, next.map { it.name }.toSet()) }
    }

    private companion object {
        const val PREFS = "search"
        const val KEY_TYPES = "types"
    }
}
