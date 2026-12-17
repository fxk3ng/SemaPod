/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import android.content.Context
import app.semapod.BuildConfig
import app.semapod.player.backup.BackupManager
import app.semapod.player.library.LibraryRepository
import app.semapod.sema.data.SemaPodDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Local backup/restore (S1-09): the backup embeds the library's OPML export. */
@Module
@InstallIn(SingletonComponent::class)
object BackupWiring {
    @Provides
    @Singleton
    fun backupManager(
        @ApplicationContext context: Context,
        db: SemaPodDatabase,
        library: LibraryRepository,
    ): BackupManager = BackupManager(
        context = context,
        db = db,
        appVersion = BuildConfig.VERSION_NAME,
        opml = library::exportOpml,
        nowMs = System::currentTimeMillis,
    )
}
