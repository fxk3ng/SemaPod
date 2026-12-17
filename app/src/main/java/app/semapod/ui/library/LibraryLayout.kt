/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import android.content.Context
import androidx.core.content.edit
import app.semapod.sema.data.library.PodcastWithCount
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class LibrarySort {
    /** The podcast with the most recently released episode first; podcasts without dated episodes last. */
    NEWEST_EPISODE,

    /** A–Z by title, case-insensitive. */
    NAME,
}

/** The library's three views: subscriptions as a list or a grid, or new episodes as a magazine (S1-22). */
enum class LibraryView { LIST, GRID, JOURNAL }

/** How far back the Journal reaches (S1-22). */
enum class JournalPeriod { DAY, WEEK, MONTH }

/** How the library lists subscriptions. Kept on the phone between launches. */
data class LibraryLayout(
    val sort: LibrarySort = LibrarySort.NEWEST_EPISODE,
    val view: LibraryView = LibraryView.LIST,
    /** S1-20: the grid's tile width, set by pinching. */
    val gridCellDp: Int = DEFAULT_CELL_DP,
    val period: JournalPeriod = JournalPeriod.WEEK,
    /** S1-22: only shows filed under this category (`PodcastCategories.main`); null = all. */
    val category: String? = null,
) {
    companion object {
        const val DEFAULT_CELL_DP = 112
        const val MIN_CELL_DP = 72
        const val MAX_CELL_DP = 240

        /** The tile width after a pinch step of [factor], kept between [MIN_CELL_DP] and [MAX_CELL_DP]. */
        fun zoomCell(cellDp: Float, factor: Float): Float =
            (cellDp * factor).coerceIn(MIN_CELL_DP.toFloat(), MAX_CELL_DP.toFloat())
    }
}

fun List<PodcastWithCount>.sortedFor(sort: LibrarySort): List<PodcastWithCount> {
    val byName = compareBy(String.CASE_INSENSITIVE_ORDER) { p: PodcastWithCount -> p.title ?: p.feedUrl }
    return when (sort) {
        LibrarySort.NAME -> sortedWith(byName)

        LibrarySort.NEWEST_EPISODE -> sortedWith(
            compareByDescending<PodcastWithCount> { it.newestEpisodeMs ?: Long.MIN_VALUE }.then(byName),
        )
    }
}

@Singleton
class LibraryLayoutStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        LibraryLayout(
            sort = LibrarySort.entries.firstOrNull { it.name == prefs.getString(KEY_SORT, null) }
                ?: LibrarySort.NEWEST_EPISODE,
            view = LibraryView.entries.firstOrNull { it.name == prefs.getString(KEY_VIEW, null) }
                ?: if (prefs.getBoolean(KEY_GRID, false)) LibraryView.GRID else LibraryView.LIST,
            gridCellDp = prefs.getInt(KEY_CELL, LibraryLayout.DEFAULT_CELL_DP),
            period = JournalPeriod.entries.firstOrNull { it.name == prefs.getString(KEY_PERIOD, null) }
                ?: JournalPeriod.WEEK,
            category = prefs.getString(KEY_CATEGORY, null),
        ),
    )
    val layout: StateFlow<LibraryLayout> = state.asStateFlow()

    fun update(layout: LibraryLayout) {
        state.value = layout
        prefs.edit {
            putString(KEY_SORT, layout.sort.name)
            putString(KEY_VIEW, layout.view.name)
            putInt(KEY_CELL, layout.gridCellDp)
            putString(KEY_PERIOD, layout.period.name)
            putString(KEY_CATEGORY, layout.category)
        }
    }

    private companion object {
        const val PREFS = "library"
        const val KEY_SORT = "sort"
        const val KEY_GRID = "grid" // before S1-22; read once as the view
        const val KEY_VIEW = "view"
        const val KEY_PERIOD = "journal_period"
        const val KEY_CATEGORY = "category"
        const val KEY_CELL = "grid_cell_dp"
    }
}
