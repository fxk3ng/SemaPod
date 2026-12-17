/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.BuildConfig
import app.semapod.player.discovery.AppleCharts
import app.semapod.player.discovery.PodcastDirectory
import app.semapod.player.discovery.PodcastIndex
import app.semapod.player.discovery.PodcastIndexCredentials
import app.semapod.player.discovery.UrlConnectionTransport
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.Locale
import javax.inject.Singleton

/**
 * Directory features. [directory] searches fyyd and Apple (no keys) plus Podcast Index when this build has its
 * key; [podcastIndex] is null without the key (trending and people lookup need it).
 */
class Discovery(
    val podcastIndex: PodcastIndex?,
    val directory: PodcastDirectory,
    val charts: AppleCharts,
    /** The phone's region (ISO 3166 alpha-2) for Apple's store and charts; null when unset. */
    val country: String?,
)

@Module
@InstallIn(SingletonComponent::class)
object DiscoveryModule {
    @Provides
    @Singleton
    fun discovery(): Discovery {
        val transport = UrlConnectionTransport()
        // Generic: no device, account or user identifiers (CLAUDE.md privacy rules).
        val userAgent = "SemaPod/${BuildConfig.VERSION_NAME}"
        val index = PodcastIndex.create(
            credentials = PodcastIndexCredentials(
                BuildConfig.PODCAST_INDEX_API_KEY,
                BuildConfig.PODCAST_INDEX_API_SECRET,
            ),
            transport = transport,
            userAgent = userAgent,
        )
        // Apple ranks per store; the phone's region keeps local shows near the top. Nothing else about the user.
        val country = Locale.getDefault().country.takeIf { it.isNotEmpty() }
        return Discovery(
            podcastIndex = index,
            directory = PodcastDirectory.standard(transport, userAgent, country, index),
            charts = AppleCharts(transport, userAgent),
            country = country,
        )
    }
}
