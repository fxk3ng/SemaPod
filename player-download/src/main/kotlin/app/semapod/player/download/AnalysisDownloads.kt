/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadEntity
import app.semapod.sema.data.download.DownloadState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Whether analyses start by themselves at all (Settings); without them nothing is fetched for one. */
fun interface AnalysesRun {
    fun enabled(): Boolean
}

/**
 * S5-55 (ADR-030): the episodes of podcasts set to "download only to analyse". The newest unplayed ones without a
 * transcript are fetched on Wi-Fi while the phone charges, [AT_ONCE] files at a time; each file goes as soon as the
 * analysis has heard it and the next one comes. The analysis stays, for the stream too.
 */
@Singleton
class AnalysisDownloads @Inject constructor(
    private val db: SemaPodDatabase,
    private val settings: DownloadSettings,
    private val scheduler: DownloadScheduler,
    private val manager: DownloadManager,
    private val clock: DownloadClock,
    private val analyses: AnalysesRun,
) {
    private val dao = db.downloadDao()
    private val lock = Mutex()

    fun observe(podcastId: Long): Flow<Boolean> =
        db.autoAnalysisDao().observeAnalyseOnly(podcastId).map { it == true }.distinctUntilChanged()

    /** Off: what hasn't arrived yet isn't fetched any more; files that are here are still analysed. */
    suspend fun setEnabled(podcastId: Long, enabled: Boolean) {
        db.autoAnalysisDao().setAnalyseOnly(podcastId, enabled)
        topUp()
    }

    /** Fetches the next episodes, up to [AT_ONCE] files; drops what is no longer wanted. */
    suspend fun topUp() = lock.withLock {
        val candidates = dao.analysisCandidates()
        val wanted = candidates.map { it.podcastId }.toSet()
        val here = dao.analysisOnly().filterNot { dropped(it, wanted) }
        if (!analyses.enabled()) return@withLock
        val heard = dao.transcribed().toSet()
        val slots = DownloadPolicy.autoSlots(candidates, settings.preferences.value.keepPerPodcast)
        DownloadPolicy.toEnqueue(slots.filter { it.episodeId !in heard })
            .take((AT_ONCE - here.size).coerceAtLeast(0))
            .forEach { fetch(it) }
    }

    /** True if [row] went: its podcast no longer asks for it, or no analysis has come for it in [WAIT_MS]. */
    private suspend fun dropped(row: DownloadEntity, wanted: Set<Long>): Boolean {
        val podcastId = db.episodeDao().get(row.episodeId)?.podcastId
        val unwanted = row.state != DownloadState.DONE && podcastId !in wanted
        val stale = row.state == DownloadState.DONE && clock.nowMs() - (row.completedMs ?: 0) > WAIT_MS
        when {
            unwanted -> {
                manager.cancel(row.episodeId)
                dao.forget(row.episodeId)
            }

            // The row stays as REMOVED, so the episode isn't fetched again and again.
            stale -> release(row)
        }
        return unwanted || stale
    }

    private suspend fun fetch(episodeId: Long) {
        dao.save(
            DownloadEntity(
                episodeId = episodeId,
                state = DownloadState.QUEUED,
                auto = true,
                requestedMs = clock.nowMs(),
                analysisOnly = true,
            ),
        )
        scheduler.enqueue(episodeId, wifiOnly = true, whileCharging = true)
    }

    /**
     * The analysis has heard [episodeId]. A file fetched only for it goes and nothing remembers the download, so the
     * episode can still be downloaded by hand or by rule.
     */
    suspend fun heard(episodeId: Long) {
        val row = dao.get(episodeId)?.takeIf { it.analysisOnly && it.state == DownloadState.DONE } ?: return
        if (release(row)) dao.forget(episodeId)
        topUp()
    }

    /** S5-58: the analysis can't read [episodeId]'s file: it goes, and isn't fetched again. */
    suspend fun unusable(episodeId: Long) {
        val row = dao.get(episodeId)?.takeIf { it.analysisOnly && it.state == DownloadState.DONE } ?: return
        release(row)
        topUp()
    }

    /** Deletes the file, unless the episode plays or is in the queue: then it is an automatic download from now on. */
    private suspend fun release(row: DownloadEntity): Boolean {
        val queued = row.episodeId in db.playbackDao().queueIds()
        if (queued) dao.save(row.copy(analysisOnly = false)) else manager.delete(row.episodeId)
        return !queued
    }

    companion object {
        /** Enough that the next episode is here when one is done; on a phone they are some 100 MB together. */
        const val AT_ONCE = 3

        /** A week: the analysis is off, has no model, or can't read the file. */
        const val WAIT_MS = 7L * 24 * 60 * 60 * 1000
    }
}
