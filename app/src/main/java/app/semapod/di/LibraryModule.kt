/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import android.content.Context
import app.semapod.BuildConfig
import app.semapod.player.feed.fetch.FeedFetcher
import app.semapod.player.feed.fetch.UrlConnectionFeedHttp
import app.semapod.player.library.EpisodeAudioFile
import app.semapod.player.library.PublisherImporter
import app.semapod.player.library.WallClock
import app.semapod.sema.data.SemaPodDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LibraryModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): SemaPodDatabase = SemaPodDatabase.open(context)

    /** Feed hosts see this User-Agent: app name and version only, nothing that identifies the user or device. */
    @Provides
    @Singleton
    fun feedFetcher(): FeedFetcher =
        FeedFetcher(UrlConnectionFeedHttp(), userAgent = "SemaPod/${BuildConfig.VERSION_NAME}")

    @Provides
    fun clock(): WallClock = WallClock { System.currentTimeMillis() }

    /** Chapter and transcript files the publisher linked in its feed; same generic User-Agent as feed refreshes. */
    @Provides
    @Singleton
    fun publisherImporter(db: SemaPodDatabase, audio: EpisodeAudioFile, clock: WallClock): PublisherImporter =
        PublisherImporter(db, UrlConnectionFeedHttp(), "SemaPod/${BuildConfig.VERSION_NAME}", audio, clock)
}
