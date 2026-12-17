/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.library

import android.content.Context
import androidx.core.content.edit
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Background refresh period. [MANUAL] turns background refresh off. */
@Suppress("MagicNumber") // the values are the hours
enum class RefreshInterval(val hours: Long) {
    MANUAL(0),
    HOURLY(1),
    EVERY_2_HOURS(2),
    EVERY_4_HOURS(4),
    EVERY_8_HOURS(8),
    EVERY_12_HOURS(12),
    DAILY(24),
}

data class RefreshPreferences(
    val interval: RefreshInterval = RefreshInterval.EVERY_4_HOURS,
    val unmeteredOnly: Boolean = false,
)

/**
 * Stored in plain SharedPreferences (no DataStore dependency for two values). Part of the S1-09 local backup;
 * excluded from OS cloud backup like everything else (allowBackup=false).
 */
@Singleton
class RefreshSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("library_refresh", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val preferences: StateFlow<RefreshPreferences> = state.asStateFlow()

    fun update(transform: (RefreshPreferences) -> RefreshPreferences) {
        val next = transform(state.value)
        prefs.edit {
            putString(KEY_INTERVAL, next.interval.name)
            putBoolean(KEY_UNMETERED, next.unmeteredOnly)
        }
        state.value = next
    }

    private fun read() = RefreshPreferences(
        interval = prefs.getString(KEY_INTERVAL, null)
            ?.let { name -> RefreshInterval.entries.firstOrNull { it.name == name } }
            ?: RefreshInterval.EVERY_4_HOURS,
        unmeteredOnly = prefs.getBoolean(KEY_UNMETERED, false),
    )

    private companion object {
        const val KEY_INTERVAL = "interval"
        const val KEY_UNMETERED = "unmetered_only"
    }
}

/** WorkManager wiring for feed refresh: one unique periodic job, plus an on-demand queue. */
@Singleton
class RefreshScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: RefreshSettings,
) {
    private val workManager get() = WorkManager.getInstance(context)

    /** Call at app start and after every settings change. UPDATE keeps the current period's timing where possible. */
    fun applySchedule() {
        val prefs = settings.preferences.value
        if (prefs.interval == RefreshInterval.MANUAL) {
            workManager.cancelUniqueWork(PERIODIC_WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<FeedRefreshWorker>(prefs.interval.hours, TimeUnit.HOURS)
            .setConstraints(constraints(prefs.unmeteredOnly, requireBatteryNotLow = true))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Refreshes [podcastIds] (or everything when null) as soon as there is a network. Requests queue up in order. */
    fun refreshNow(podcastIds: List<Long>? = null) {
        val request = OneTimeWorkRequestBuilder<FeedRefreshWorker>()
            .setConstraints(constraints(unmeteredOnly = false, requireBatteryNotLow = false))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .apply { podcastIds?.let { setInputData(workDataOf(FeedRefreshWorker.KEY_IDS to it.toLongArray())) } }
            .build()
        workManager.enqueueUniqueWork(ON_DEMAND_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    private fun constraints(unmeteredOnly: Boolean, requireBatteryNotLow: Boolean) = Constraints.Builder()
        .setRequiredNetworkType(if (unmeteredOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(requireBatteryNotLow)
        .build()

    companion object {
        const val PERIODIC_WORK = "feed-refresh-periodic"
        const val ON_DEMAND_WORK = "feed-refresh-now"
        private const val BACKOFF_MINUTES = 15L
    }
}

@HiltWorker
class FeedRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: LibraryRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ids = inputData.getLongArray(KEY_IDS)?.toList()
        val summary = if (ids == null) repository.refreshAll() else repository.refresh(ids)
        // Per-feed failures are stored on the feed. Retry only when nothing at all got through (likely offline).
        val everythingFailed = summary.outcomes.isNotEmpty() && summary.failed == summary.outcomes.size
        return if (everythingFailed && runAttemptCount < MAX_RETRIES) {
            Result.retry()
        } else {
            Result.success(workDataOf(KEY_NEW_EPISODES to summary.newEpisodes, KEY_FAILED to summary.failed))
        }
    }

    companion object {
        const val KEY_IDS = "podcast_ids"
        const val KEY_NEW_EPISODES = "new_episodes"
        const val KEY_FAILED = "failed"
        private const val MAX_RETRIES = 3
    }
}
