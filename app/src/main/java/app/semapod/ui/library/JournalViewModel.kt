/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.sema.data.SemaPodDatabase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.ZoneId
import javax.inject.Inject

/** The Journal's stories for the chosen period (S1-22); teasers are built off the main thread. */
@HiltViewModel
class JournalViewModel @Inject constructor(db: SemaPodDatabase, layouts: LibraryLayoutStore) : ViewModel() {
    @OptIn(ExperimentalCoroutinesApi::class)
    val page: StateFlow<JournalPage> = layouts.layout.map { it.period }.distinctUntilChanged()
        .flatMapLatest { period ->
            val zone = ZoneId.systemDefault()
            val since = Journal.since(period, System.currentTimeMillis(), zone)
            val dao = db.journalDao()
            combine(dao.observeSince(since, Journal.LIMIT), dao.observeCountSince(since)) { rows, total ->
                Journal.page(rows, period, zone).copy(total = total)
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), JournalPage())

    private companion object {
        const val STOP_MS = 5_000L
    }
}
