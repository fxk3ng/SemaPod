/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.notify

import android.content.Intent
import android.net.Uri

/** What a notification or a `semapod://` link opens in [app.semapod.MainActivity]. */
sealed interface DeepLink {
    fun intent(base: Intent): Intent

    data class Episode(val episodeId: Long) : DeepLink {
        override fun intent(base: Intent): Intent = base.putExtra(EXTRA_EPISODE, episodeId)
    }

    /**
     * `semapod://episode/{guid}?t={seconds}` (S4-05): an episode by its feed's guid, so the link means the same on
     * another phone. Anyone can write such a link, so it only opens the page; playing is asked first.
     */
    data class Guid(val guid: String, val startMs: Long?) : DeepLink {
        override fun intent(base: Intent): Intent = base.setAction(Intent.ACTION_VIEW).setData(uri(guid, startMs))
    }

    /** The Episodes tab, New. */
    data object NewEpisodes : DeepLink {
        override fun intent(base: Intent): Intent = base.putExtra(EXTRA_NEW_EPISODES, true)
    }

    companion object {
        private const val EXTRA_EPISODE = "app.semapod.extra.EPISODE"
        private const val EXTRA_NEW_EPISODES = "app.semapod.extra.NEW_EPISODES"

        private const val SCHEME = "semapod"
        private const val HOST = "episode"
        private const val MS_PER_S = 1_000L

        fun uri(guid: String, startMs: Long?): Uri = Uri.Builder().scheme(SCHEME).authority(HOST).appendPath(guid)
            .apply { startMs?.let { appendQueryParameter("t", (it / MS_PER_S).toString()) } }
            .build()

        fun link(uri: Uri): Guid? {
            if (uri.scheme != SCHEME || uri.host != HOST) return null
            // A guid is often an address itself; whoever wrote the link may not have escaped its slashes.
            val guid = uri.path?.removePrefix("/")?.takeIf { it.isNotBlank() }
            val t = uri.getQueryParameter("t")?.toLongOrNull()?.takeIf { it in 0..Int.MAX_VALUE }
            return guid?.let { Guid(it, t?.times(MS_PER_S)) }
        }

        fun from(intent: Intent?): DeepLink? = when {
            intent == null -> null
            intent.action == Intent.ACTION_VIEW -> intent.data?.let(::link)
            intent.hasExtra(EXTRA_EPISODE) -> intent.getLongExtra(EXTRA_EPISODE, -1).takeIf { it >= 0 }?.let(::Episode)
            intent.getBooleanExtra(EXTRA_NEW_EPISODES, false) -> NewEpisodes
            else -> null
        }
    }
}
