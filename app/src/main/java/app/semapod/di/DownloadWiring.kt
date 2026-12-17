/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import android.content.Context
import android.os.storage.StorageManager
import app.semapod.BuildConfig
import app.semapod.player.download.AnalysisDownloads
import app.semapod.player.download.DownloadManager
import app.semapod.player.download.EpisodeDownloader
import app.semapod.player.library.EpisodeAudioFile
import app.semapod.player.library.LibraryHook
import app.semapod.player.library.RefreshSummary
import app.semapod.player.playback.LocalEpisodeFiles
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.io.File
import java.net.URI
import javax.inject.Singleton

/** Connects downloads (S1-05) to the library and the player, which don't know about each other. */
@Module
@InstallIn(SingletonComponent::class)
object DownloadWiring {
    /** Audio hosts see the same generic User-Agent as feed hosts. */
    @Provides
    @Singleton
    fun downloader(@ApplicationContext context: Context): EpisodeDownloader {
        val storage = context.getSystemService(StorageManager::class.java)
        return EpisodeDownloader(
            userAgent = "SemaPod/${BuildConfig.VERSION_NAME}",
            // Free space as Android counts it: includes cache files it would clear for us (S5-02).
            // Unknown (no volume for the path): let it run; a full disk then still fails cleanly with ENOSPC.
            freeBytes = { dir ->
                runCatching { storage.getAllocatableBytes(storage.getUuidForPath(dir)) }.getOrDefault(Long.MAX_VALUE)
            },
        )
    }

    @Provides
    fun localFiles(manager: DownloadManager): LocalEpisodeFiles = LocalEpisodeFiles(manager::localUri)

    @Provides
    fun audioFiles(manager: DownloadManager): EpisodeAudioFile =
        EpisodeAudioFile { id -> manager.localUri(id)?.let { File(URI(it)) } }

    @Provides
    @IntoSet
    fun libraryHook(manager: DownloadManager, forAnalysis: AnalysisDownloads): LibraryHook = object : LibraryHook {
        override suspend fun afterRefresh(summary: RefreshSummary) {
            manager.applyRules()
            forAnalysis.topUp()
        }

        override suspend fun afterUnsubscribe(podcastId: Long) {
            manager.sweepOrphans()
        }
    }
}
