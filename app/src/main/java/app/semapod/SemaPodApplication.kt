/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.semapod.BuildConfig
import app.semapod.player.backup.StartupRestore
import app.semapod.player.download.DownloadManager
import app.semapod.player.download.DownloadModule
import app.semapod.player.library.RefreshScheduler
import app.semapod.sema.analysis.AnalysisModule
import app.semapod.sema.analysis.audio.LeftoverPcm
import app.semapod.sema.data.SemaPodDatabase
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject

/** WorkManager is initialised on demand with Hilt's worker factory (default initializer removed in the manifest). */
@HiltAndroidApp
class SemaPodApplication :
    Application(),
    Configuration.Provider,
    SingletonImageLoader.Factory {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var refreshScheduler: RefreshScheduler

    @Inject lateinit var downloadManager: DownloadManager

    /** Lives as long as the process; for background reactions that aren't tied to a screen. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Artwork: the image URLs feeds declare, fetched from the publishers' hosts like their audio, with the same
     * generic User-Agent; cached on the phone. Nothing else is sent.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(
                OkHttpNetworkFetcherFactory(
                    callFactory = {
                        OkHttpClient.Builder()
                            .addInterceptor { chain ->
                                chain.proceed(
                                    chain.request().newBuilder()
                                        .header("User-Agent", "SemaPod/${BuildConfig.VERSION_NAME}")
                                        .build(),
                                )
                            }
                            .build()
                    },
                ),
            )
        }
        .crossfade(true)
        .build()

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        // Before Hilt injects anything: nothing may have the DB or settings open while a restore swaps them (S1-09).
        StartupRestore.applyIfPending(
            this,
            SemaPodDatabase.FILE_NAME,
            File(filesDir, DownloadModule.DIRECTORY_NAME),
        )
        super.onCreate()
        refreshScheduler.applySchedule()
        downloadManager.start(appScope)
        appScope.launch(Dispatchers.IO) {
            LeftoverPcm.sweep(File(filesDir, AnalysisModule.PCM_DIRECTORY), System.currentTimeMillis())
        }
    }
}
