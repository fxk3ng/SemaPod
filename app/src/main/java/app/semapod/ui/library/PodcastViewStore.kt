/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Filter and sort per podcast, kept across app starts (a serial show stays "oldest first"). */
@Singleton
class PodcastViewStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val changes = MutableStateFlow(0)

    fun view(podcastId: Long): Flow<PodcastView> = changes.map { read(podcastId) }.distinctUntilChanged()

    fun set(podcastId: Long, view: PodcastView) {
        prefs.edit {
            putString("$podcastId.show", view.show.name)
            putBoolean("$podcastId.oldest", view.oldestFirst)
        }
        changes.value++
    }

    private fun read(podcastId: Long) = PodcastView(
        show =
        EpisodeShow.entries.firstOrNull { it.name == prefs.getString("$podcastId.show", null) } ?: EpisodeShow.ALL,
        oldestFirst = prefs.getBoolean("$podcastId.oldest", false),
    )

    private companion object {
        const val PREFS = "podcast_view"
    }
}
