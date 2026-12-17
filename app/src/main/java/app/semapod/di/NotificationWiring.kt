/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import android.content.Context
import androidx.core.content.edit
import app.semapod.notify.NewEpisodeAlerts
import app.semapod.notify.NewEpisodeNotifications
import app.semapod.notify.Watermark
import app.semapod.player.library.LibraryHook
import app.semapod.player.library.RefreshSummary
import app.semapod.sema.data.SemaPodDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/** S1-17: after each refresh, notify about new episodes of podcasts with the bell on. */
@Module
@InstallIn(SingletonComponent::class)
object NotificationWiring {
    @Provides
    @IntoSet
    fun newEpisodeHook(
        @ApplicationContext context: Context,
        db: SemaPodDatabase,
        notifications: NewEpisodeNotifications,
    ): LibraryHook {
        val alerts = NewEpisodeAlerts(db.newEpisodeDao(), PrefsWatermark(context), notifications::post)
        return object : LibraryHook {
            override suspend fun afterRefresh(summary: RefreshSummary) = alerts.check()
        }
    }

    private class PrefsWatermark(context: Context) : Watermark {
        private val prefs = context.getSharedPreferences("new_episodes", Context.MODE_PRIVATE)

        override fun get(): Long? = prefs.getLong(KEY, -1).takeIf { it >= 0 }

        override fun set(value: Long) = prefs.edit { putLong(KEY, value) }

        private companion object {
            const val KEY = "watermark"
        }
    }
}
