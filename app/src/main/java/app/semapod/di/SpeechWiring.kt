/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.EnhancerStream
import app.semapod.ai.api.SpeechEnhancer
import app.semapod.player.playback.EnhanceSource
import app.semapod.player.playback.EnhancerStreams
import app.semapod.sema.data.SemaPodDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import javax.inject.Singleton

/** S3-06a (ADR-020): "clean up speech" on playback, per podcast. */
@Module
@InstallIn(SingletonComponent::class)
object SpeechWiring {
    /** The podcast's switch. */
    @Provides
    fun enhanceSource(db: SemaPodDatabase): EnhanceSource = EnhanceSource { episodeId ->
        db.newEpisodeDao().observeEnhanceSpeechOfEpisode(episodeId).map { it == true }
    }

    @Provides
    @Singleton
    fun enhancerStreams(router: CapabilityRouter): EnhancerStreams = RoutedEnhancerStreams(router)
}

/**
 * The router's enhancer, asked once. The first ask happens when the player configures its audio (it loads the
 * native library, on a background dispatcher, while the playback thread waits); none on this device → null.
 */
private class RoutedEnhancerStreams(private val router: CapabilityRouter) : EnhancerStreams {
    private val enhancer: SpeechEnhancer? by lazy {
        runBlocking(Dispatchers.Default) { runCatching { router.speechEnhancer() }.getOrNull() }
    }

    override fun factory(): ((Int, Float) -> EnhancerStream)? =
        enhancer?.let { e -> { rate, limit -> e.open(rate, limit) } }
}
