/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import android.content.Context
import androidx.work.WorkManager
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import java.io.File

@Module
@InstallIn(SingletonComponent::class)
abstract class DownloadModule {
    @Binds
    abstract fun scheduler(impl: WorkManagerDownloadScheduler): DownloadScheduler

    /** Empty unless the app binds some (it starts on-device analysis). */
    @Multibinds
    abstract fun listeners(): Set<DownloadListener>

    companion object {
        /** Resolved lazily: the app's Configuration.Provider must be in place before first use. */
        @Provides
        fun workManager(@ApplicationContext context: Context): WorkManager = WorkManager.getInstance(context)

        /** App-private: no storage permission, removed on uninstall, excluded from backup (allowBackup=false). */
        @Provides
        fun directory(@ApplicationContext context: Context): DownloadDirectory =
            DownloadDirectory { File(context.filesDir, DIRECTORY_NAME) }

        /** Under `filesDir`; S1-09's restore checks which downloaded files exist on this phone. */
        const val DIRECTORY_NAME = "downloads"

        @Provides
        fun clock(): DownloadClock = DownloadClock(System::currentTimeMillis)
    }
}
