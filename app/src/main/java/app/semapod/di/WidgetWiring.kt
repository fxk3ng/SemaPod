/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import android.content.Context
import app.semapod.player.playback.NowPlayingSink
import app.semapod.widget.NowPlayingWidget
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/** The playback service tells the home-screen widget what's playing (S1-08). */
@Module
@InstallIn(SingletonComponent::class)
object WidgetWiring {
    @Provides
    @IntoSet
    fun widget(@ApplicationContext context: Context): NowPlayingSink =
        NowPlayingSink { NowPlayingWidget.push(context, it) }
}
