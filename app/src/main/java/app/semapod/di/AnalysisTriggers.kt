/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.analysis.AutoAnalysisSettings
import app.semapod.analysis.LookAhead
import app.semapod.analysis.StreamMatcher
import app.semapod.player.download.AnalysesRun
import app.semapod.player.download.DownloadListener
import app.semapod.player.download.DownloadManager
import app.semapod.player.playback.NowPlayingSink
import app.semapod.player.playback.StreamCache
import app.semapod.player.playback.StreamCacheListener
import app.semapod.player.playback.StreamPrefetchGate
import app.semapod.sema.analysis.AnalysisMode
import app.semapod.sema.analysis.AnalysisScheduler
import app.semapod.sema.analysis.AutoAnalysisGate
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * When on-device analysis starts by itself: as soon as a download (or, S5-27, a streamed file in the cache) is
 * complete, and when such an episode starts playing (covers files downloaded before analysis existed, and new
 * stage versions). Both ask for [AnalysisMode.SOON], which never restarts work already running; stages that are
 * up to date skip themselves. Only where Settings and the podcast allow it (S2-13, [AutoAnalysisSettings]).
 */
@Module
@InstallIn(SingletonComponent::class)
object AnalysisTriggers {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    fun gate(settings: AutoAnalysisSettings): AutoAnalysisGate = settings

    /** S5-55: no files are fetched for analyses that wouldn't start. */
    @Provides
    fun analysesRun(settings: AutoAnalysisSettings): AnalysesRun = AnalysesRun { settings.enabled.value }

    @Provides
    @IntoSet
    fun afterDownload(scheduler: AnalysisScheduler, gate: AutoAnalysisGate): DownloadListener =
        DownloadListener { id -> scope.launch { if (gate.allows(id)) scheduler.enqueue(id, AnalysisMode.SOON) } }

    @Provides
    @IntoSet
    fun onPlay(
        scheduler: AnalysisScheduler,
        downloads: DownloadManager,
        streams: StreamCache,
        gate: AutoAnalysisGate,
    ): NowPlayingSink {
        var last: Long? = null
        return NowPlayingSink { state ->
            val id = state.episodeId
            if (state.isPlaying && id != null && id != last) {
                last = id
                scope.launch(Dispatchers.IO) {
                    val audio = downloads.localUri(id) != null || streams.isComplete(id)
                    if (audio && gate.allows(id)) scheduler.enqueue(id, AnalysisMode.SOON)
                }
            }
        }
    }

    /** S5-27: a stream complete in the cache is analysed as a download is (from a copy of the same bytes). */
    @Provides
    @IntoSet
    fun afterStreamCached(scheduler: AnalysisScheduler, gate: AutoAnalysisGate): StreamCacheListener =
        StreamCacheListener { id -> scope.launch { if (gate.allows(id)) scheduler.enqueue(id, AnalysisMode.SOON) } }

    /** S5-27b: the cached start of a stream fetched a window at a time is analysed as it grows. */
    @Provides
    @IntoSet
    fun lookAhead(ahead: LookAhead): StreamCacheListener = object : StreamCacheListener {
        override suspend fun completed(episodeId: Long) = ahead.forget(episodeId)

        override suspend fun grew(episodeId: Long) = ahead.grew(episodeId)
    }

    /** S5-71: a stream of an episode analysed from another copy is matched to that copy by sound as it is cached. */
    @Provides
    @IntoSet
    fun streamMatch(matcher: StreamMatcher): StreamCacheListener = object : StreamCacheListener {
        override suspend fun completed(episodeId: Long) = matcher.cached(episodeId)

        override suspend fun grew(episodeId: Long) = matcher.cached(episodeId)
    }

    /** S5-27: streams are fetched ahead only where the analysis would run (ADR-023). */
    @Provides
    fun prefetchGate(gate: AutoAnalysisGate): StreamPrefetchGate = StreamPrefetchGate { gate.allows(it) }
}
