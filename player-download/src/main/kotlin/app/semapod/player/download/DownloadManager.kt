/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import android.content.Context
import androidx.core.content.edit
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadEntity
import app.semapod.sema.data.download.DownloadState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class DownloadPreferences(
    val wifiOnly: Boolean = true,
    val deleteAfterPlayed: Boolean = true,
    val keepPerPodcast: Int = DEFAULT_KEEP,
    /** 0 = no limit. */
    val storageLimitMb: Int = DEFAULT_LIMIT_MB,
) {
    val limitBytes: Long? get() = storageLimitMb.takeIf { it > 0 }?.let { it * BYTES_PER_MB }

    companion object {
        const val DEFAULT_KEEP = 3
        const val DEFAULT_LIMIT_MB = 4096
        private const val BYTES_PER_MB = 1024L * 1024L
    }
}

@Singleton
class DownloadSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        DownloadPreferences(
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
            deleteAfterPlayed = prefs.getBoolean(KEY_DELETE_PLAYED, true),
            keepPerPodcast = prefs.getInt(KEY_KEEP, DownloadPreferences.DEFAULT_KEEP),
            storageLimitMb = prefs.getInt(KEY_LIMIT_MB, DownloadPreferences.DEFAULT_LIMIT_MB),
        ),
    )
    val preferences: StateFlow<DownloadPreferences> = state.asStateFlow()

    fun update(transform: (DownloadPreferences) -> DownloadPreferences) {
        val next = transform(state.value)
        prefs.edit {
            putBoolean(KEY_WIFI_ONLY, next.wifiOnly)
            putBoolean(KEY_DELETE_PLAYED, next.deleteAfterPlayed)
            putInt(KEY_KEEP, next.keepPerPodcast)
            putInt(KEY_LIMIT_MB, next.storageLimitMb)
        }
        state.value = next
    }

    private companion object {
        const val KEY_WIFI_ONLY = "wifi_only"
        const val KEY_DELETE_PLAYED = "delete_after_played"
        const val KEY_KEEP = "keep_per_podcast"
        const val KEY_LIMIT_MB = "storage_limit_mb"
    }
}

/** Where download work runs; WorkManager in the app, a fake in tests. */
interface DownloadScheduler {
    /**
     * [whileCharging]: only then (S5-55). [again]: replaces a job that still waits, whose conditions no longer hold.
     */
    fun enqueue(episodeId: Long, wifiOnly: Boolean, whileCharging: Boolean = false, again: Boolean = false)

    fun cancel(episodeId: Long)
}

/** App-private download directory (deleted with the app; never backed up, ADR-008). */
fun interface DownloadDirectory {
    fun get(): File
}

/**
 * Downloads (PLAN S1-05, ADR-008): what the UI calls, plus the rules that run after each feed refresh and when
 * an episode is played to the end. Files live in [DownloadDirectory]; the `download` table is the source of truth
 * and [sweepOrphans] removes anything on disk it doesn't know.
 */
@Suppress("TooManyFunctions") // the module's facade: UI actions, rules and housekeeping
@Singleton
class DownloadManager @Inject constructor(
    private val db: SemaPodDatabase,
    private val settings: DownloadSettings,
    private val scheduler: DownloadScheduler,
    private val directory: DownloadDirectory,
    private val clock: DownloadClock,
) {
    private val dao = db.downloadDao()
    private val rulesLock = Mutex()

    fun observeForPodcast(podcastId: Long): Flow<Map<Long, DownloadEntity>> =
        dao.observeForPodcast(podcastId).map { list -> list.associateBy { it.episodeId } }

    val storedBytes: Flow<Long> = dao.observeStoredBytes()

    /** Downloads [episodeId] (again). Keeps a partial file and its validators so the worker can resume. */
    suspend fun download(episodeId: Long, auto: Boolean = false) {
        val existing = dao.get(episodeId)
        if (existing?.state == DownloadState.DONE && fileOf(existing)?.exists() == true) {
            // Fetched for the analysis (S5-55): now the listener wants to keep it.
            if (existing.analysisOnly) dao.save(existing.copy(analysisOnly = false, auto = auto))
            return
        }
        val keepPart = existing?.state == DownloadState.FAILED || existing?.state == DownloadState.QUEUED
        dao.save(
            DownloadEntity(
                episodeId = episodeId,
                state = DownloadState.QUEUED,
                auto = auto && (existing?.auto ?: true),
                fileName = existing?.fileName,
                bytesDone = if (keepPart) existing.bytesDone else 0,
                bytesTotal = existing?.bytesTotal,
                etag = existing?.etag.takeIf { keepPart },
                lastModified = existing?.lastModified.takeIf { keepPart },
                requestedMs = clock.nowMs(),
            ),
        )
        scheduler.enqueue(
            episodeId,
            settings.preferences.value.wifiOnly,
            again = existing?.analysisOnly == true && existing.state == DownloadState.QUEUED,
        )
    }

    /** Stops a queued or running download and forgets it (auto-download won't retry it). */
    suspend fun cancel(episodeId: Long) {
        scheduler.cancel(episodeId)
        remove(episodeId)
    }

    /** Deletes the file; the row stays as REMOVED so rules don't download it again. */
    suspend fun delete(episodeId: Long) = remove(episodeId)

    private suspend fun remove(episodeId: Long) {
        val row = dao.get(episodeId) ?: return
        fileOf(row)?.delete()
        partOf(row)?.delete()
        dao.save(row.copy(state = DownloadState.REMOVED, bytesDone = 0, etag = null, lastModified = null, error = null))
    }

    /** `file://` URI of a finished download, if the file is still there. */
    suspend fun localUri(episodeId: Long): String? {
        val name = dao.doneFileName(episodeId) ?: return null
        val file = File(directory.get(), name)
        return if (file.exists()) file.toURI().toString() else null
    }

    /** Auto-download podcasts: fetch new slots, then enforce delete-after-played, slots and the storage limit. */
    suspend fun applyRules() = rulesLock.withLock {
        val prefs = settings.preferences.value
        val slots = DownloadPolicy.autoSlots(dao.autoDownloadCandidates(), prefs.keepPerPodcast)
        DownloadPolicy.toEnqueue(slots).forEach { download(it, auto = true) }
        enforce(prefs, slots.map { it.episodeId }.toSet())
    }

    /** Storage rules only (after a download finishes or settings change). */
    suspend fun enforceLimits() = rulesLock.withLock {
        val prefs = settings.preferences.value
        val slots = DownloadPolicy.autoSlots(dao.autoDownloadCandidates(), prefs.keepPerPodcast)
        enforce(prefs, slots.map { it.episodeId }.toSet())
    }

    private suspend fun enforce(prefs: DownloadPreferences, autoKeep: Set<Long>) {
        val victims = DownloadPolicy.evictions(
            stored = dao.stored(),
            limitBytes = prefs.limitBytes,
            deleteAfterPlayed = prefs.deleteAfterPlayed,
            autoKeep = autoKeep,
            protectedIds = db.playbackDao().queueIds().toSet(),
        )
        victims.forEach { remove(it) }
    }

    suspend fun setAutoDownload(podcastId: Long, enabled: Boolean) {
        db.podcastDao().setAutoDownload(podcastId, enabled)
        applyRules()
    }

    fun observeAutoDownload(podcastId: Long): Flow<Boolean> =
        db.podcastDao().observeAutoDownload(podcastId).map { it == true }.distinctUntilChanged()

    /** Deletes files no live row points at (unsubscribed shows cascade-delete their rows, not their files). */
    suspend fun sweepOrphans(): Int {
        val live = dao.liveFileNames().flatMap { listOf(it, "$it$PART_SUFFIX") }.toSet()
        val orphans = directory.get().listFiles().orEmpty().filter { it.isFile && it.name !in live }
        orphans.forEach { it.delete() }
        return orphans.size
    }

    /** Starts the background reactions; call once from Application.onCreate. */
    fun start(scope: CoroutineScope) {
        scope.launch { sweepOrphans() }
        scope.launch {
            dao.observePlayedDone().collect { ids ->
                if (ids.isNotEmpty() && settings.preferences.value.deleteAfterPlayed) enforceLimits()
            }
        }
    }

    internal fun fileOf(row: DownloadEntity): File? = row.fileName?.let { File(directory.get(), it) }

    internal fun partOf(row: DownloadEntity): File? = row.fileName?.let { File(directory.get(), it + PART_SUFFIX) }

    companion object {
        const val PART_SUFFIX = ".part"
    }
}

fun interface DownloadClock {
    fun nowMs(): Long
}
