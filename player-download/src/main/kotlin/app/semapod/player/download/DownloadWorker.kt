/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadEntity
import app.semapod.sema.data.download.DownloadState
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject

/** What one attempt amounts to, for WorkManager. */
enum class RunResult { SUCCESS, RETRY, FAIL }

/**
 * One download attempt, independent of WorkManager so it can run under test against a local server: claims the
 * row, streams into `<name>.part`, renames on success, records validators for resume on failure.
 */
class DownloadRunner @Inject constructor(
    private val db: SemaPodDatabase,
    private val downloader: EpisodeDownloader,
    private val manager: DownloadManager,
    private val directory: DownloadDirectory,
    private val clock: DownloadClock,
    private val listeners: Set<@JvmSuppressWildcards DownloadListener> = emptySet(),
) {
    private val dao = db.downloadDao()

    @Suppress("ReturnCount") // guard clauses for vanished rows/episodes
    suspend fun run(episodeId: Long, attempt: Int, onProgress: suspend (Long, Long?) -> Unit = { _, _ -> }): RunResult {
        val row = dao.get(episodeId) ?: return RunResult.FAIL
        if (row.state != DownloadState.QUEUED && row.state != DownloadState.RUNNING) return RunResult.FAIL
        val episode = db.playbackDao().playable(listOf(episodeId)).firstOrNull()
        val url = episode?.enclosureUrl ?: run {
            dao.save(row.copy(state = DownloadState.FAILED, error = "No audio URL"))
            return RunResult.FAIL
        }
        val name = row.fileName ?: DownloadPolicy.fileName(episodeId, url, episode.enclosureType)
        val dir = directory.get().apply { mkdirs() }
        val part = File(dir, name + DownloadManager.PART_SUFFIX)
        val running = row.copy(state = DownloadState.RUNNING, fileName = name, error = null)
        dao.save(running)

        val latest = AtomicReference<Pair<Long, Long?>>(row.bytesDone to row.bytesTotal)
        val resume = PartValidators(row.etag, row.lastModified).takeIf { it.ifRange != null }
        val validators = AtomicReference(resume)
        val outcome = try {
            withProgressTicker(episodeId, latest, onProgress) {
                downloader.download(url, part, resume, validators::set) { done, total -> latest.set(done to total) }
            }
        } catch (e: CancellationException) {
            // WorkManager stopped us (network or storage constraint gone, system pressure): keep what arrived and
            // how to continue it, so the next run resumes instead of starting over. A cancel by the listener
            // has already marked the row REMOVED; that row is left alone.
            withContext(NonCancellable) {
                dao.requeue(
                    episodeId,
                    if (part.exists()) part.length() else 0,
                    validators.get()?.etag,
                    validators.get()?.lastModified,
                )
            }
            throw e
        }
        return when (outcome) {
            is DownloadOutcome.Done -> finish(running, outcome, part, File(dir, name))
            is DownloadOutcome.Failed -> fail(running, outcome, part, latest.get().second, attempt)
        }
    }

    /** Runs [block] while writing progress to the DB and [onProgress] once a second. */
    private suspend fun <T> withProgressTicker(
        episodeId: Long,
        latest: AtomicReference<Pair<Long, Long?>>,
        onProgress: suspend (Long, Long?) -> Unit,
        block: suspend () -> T,
    ): T = coroutineScope {
        val ticker = launch {
            while (isActive) {
                delay(PROGRESS_EVERY_MS)
                val (done, total) = latest.get()
                dao.progress(episodeId, done, total)
                onProgress(done, total)
            }
        }
        try {
            block()
        } finally {
            ticker.cancel()
        }
    }

    private suspend fun finish(
        row: DownloadEntity,
        outcome: DownloadOutcome.Done,
        part: File,
        target: File,
    ): RunResult {
        if (!part.renameTo(target)) {
            dao.save(row.copy(state = DownloadState.FAILED, error = "Couldn't move the finished file"))
            return RunResult.FAIL
        }
        dao.save(
            row.copy(
                state = DownloadState.DONE,
                bytesDone = outcome.bytes,
                bytesTotal = outcome.bytes,
                etag = outcome.validators.etag,
                lastModified = outcome.validators.lastModified,
                completedMs = clock.nowMs(),
            ),
        )
        manager.enforceLimits()
        listeners.forEach { l -> runCatching { l.downloaded(row.episodeId) } } // a listener never fails the download
        return RunResult.SUCCESS
    }

    private suspend fun fail(
        row: DownloadEntity,
        outcome: DownloadOutcome.Failed,
        part: File,
        total: Long?,
        attempt: Int,
    ): RunResult {
        val retry = outcome.retryable && attempt < MAX_ATTEMPTS
        dao.save(
            row.copy(
                state = if (retry) DownloadState.QUEUED else DownloadState.FAILED,
                bytesDone = if (part.exists()) part.length() else 0,
                bytesTotal = total,
                etag = outcome.validators?.etag,
                lastModified = outcome.validators?.lastModified,
                error = outcome.message,
            ),
        )
        return if (retry) RunResult.RETRY else RunResult.FAIL
    }

    companion object {
        const val MAX_ATTEMPTS = 5
        private const val PROGRESS_EVERY_MS = 1_000L
    }
}

@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val runner: DownloadRunner,
    private val db: SemaPodDatabase,
) : CoroutineWorker(context, params) {
    private val episodeId get() = inputData.getLong(KEY_EPISODE_ID, -1)

    override suspend fun doWork(): Result {
        val title = db.playbackDao().playable(listOf(episodeId)).firstOrNull()?.title
        runCatching { setForeground(foregroundInfo(title, 0, null)) } // may be refused in the background; fine
        val result = runner.run(episodeId, attempt = runAttemptCount + 1) { done, total ->
            runCatching { setForeground(foregroundInfo(title, done, total)) }
        }
        return when (result) {
            RunResult.SUCCESS -> Result.success()
            RunResult.RETRY -> Result.retry()
            RunResult.FAIL -> Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(null, 0, null)

    private fun foregroundInfo(title: String?, done: Long, total: Long?): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                applicationContext.getString(R.string.download_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val percent = total?.takeIf { it > 0 }?.let { (done * PERCENT / it).toInt() }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(applicationContext.getString(R.string.download_notification_title))
            .setContentText(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(PERCENT, percent ?: 0, percent == null)
            .build()
        return ForegroundInfo(
            NOTIFICATION_BASE + episodeId.toInt(),
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    companion object {
        const val KEY_EPISODE_ID = "episode_id"
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_BASE = 10_000
        private const val PERCENT = 100
    }
}

/** WorkManager-backed [DownloadScheduler]: one unique job per episode; network and storage constraints. */
class WorkManagerDownloadScheduler @Inject constructor(private val workManager: dagger.Lazy<WorkManager>) :
    DownloadScheduler {
    override fun enqueue(episodeId: Long, wifiOnly: Boolean, whileCharging: Boolean, again: Boolean) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_EPISODE_ID to episodeId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .setRequiresCharging(whileCharging)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_S, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        val policy = if (again) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        workManager.get().enqueueUniqueWork(workName(episodeId), policy, request)
    }

    override fun cancel(episodeId: Long) {
        workManager.get().cancelUniqueWork(workName(episodeId))
    }

    private fun workName(episodeId: Long) = "download-$episodeId"

    private companion object {
        const val TAG = "episode-download"
        const val BACKOFF_S = 30L
    }
}
