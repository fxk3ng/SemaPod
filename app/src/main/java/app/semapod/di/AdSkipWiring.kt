/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.ads.AdMarksSource
import app.semapod.player.playback.SkipSegment
import app.semapod.player.playback.SkipSegments
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.flow.map

/** The player's skip list (S3-02): the ad marks [app.semapod.ads.AdRules] lets it skip. */
@Module
@InstallIn(SingletonComponent::class)
object AdSkipWiring {
    @Provides
    @IntoSet
    fun detectedAds(marks: AdMarksSource): SkipSegments = SkipSegments { id ->
        marks.observe(id).map { list -> list.filter { it.skip }.map { SkipSegment(it.startMs, it.endMs) } }
    }
}
