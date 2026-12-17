/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

/** What surfaces outside the app (home-screen widget, S1-08) show about playback. */
data class NowPlaying(val episodeId: Long?, val title: String?, val podcastTitle: String?, val isPlaying: Boolean)

/**
 * Told by [PlaybackService] whenever [NowPlaying] changes, on the main thread. The app binds implementations
 * with `@IntoSet`, so this module knows nothing about widgets.
 */
fun interface NowPlayingSink {
    fun update(state: NowPlaying)
}

@Module
@InstallIn(SingletonComponent::class)
interface NowPlayingSinksModule {
    @Multibinds
    fun sinks(): Set<NowPlayingSink>

    /** Empty unless the app binds some (detected ads, S3-02). */
    @Multibinds
    fun skipSegments(): Set<SkipSegments>

    /** Empty unless the app binds some (the analysis of complete streams, S5-27). */
    @Multibinds
    fun streamCacheListeners(): Set<StreamCacheListener>
}
