/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.lifecycle.ViewModel
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeListRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

/** One day's episodes, newest first. */
data class DayReleases(val day: LocalDate, val rows: List<EpisodeListRow>)

/** The release calendar's months and days (S5-38). Which ones are shown is the screen's state. */
@HiltViewModel
class ReleaseCalendarViewModel @Inject constructor(db: SemaPodDatabase) : ViewModel() {
    private val releases = db.releaseDao()
    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun today(): LocalDate = LocalDate.now(zone)

    fun reach(): Flow<ClosedRange<YearMonth>> =
        releases.observeSpan().map { ReleaseMonth.reach(it.firstMs, it.lastMs, today(), zone) }

    fun month(month: YearMonth): Flow<ReleaseMonth> {
        val span = ReleaseMonth.span(month.atDay(1), month.atEndOfMonth(), zone)
        return releases.observeTimes(span.first, span.last + 1)
            .map { ReleaseMonth.of(month, it, zone) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    fun day(day: LocalDate): Flow<DayReleases> {
        val span = ReleaseMonth.span(day, day, zone)
        return releases.observeReleased(span.first, span.last + 1).map { DayReleases(day, it) }
    }
}
