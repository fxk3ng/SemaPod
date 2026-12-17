/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.semapod.sema.data.SemaPodDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/**
 * The media browse tree for Android Auto and other browsers (PLAN S1-08, ADR-007):
 *
 * ```
 * root ── queue       Up next (playable episodes)
 *      ├─ downloads   Downloads, newest first
 *      └─ podcasts    Podcasts ── podcast:<id> ── latest episodes
 * recent             the episode that would resume (System UI's resume card)
 * ```
 * Playable items carry the episode id as media id, the same ids every controller sends ([EpisodeMediaResolver]).
 */
class BrowseTree @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: SemaPodDatabase,
    private val resolver: EpisodeMediaResolver,
) {
    fun root(recent: Boolean): MediaItem =
        folder(if (recent) RECENT else ROOT, context.getString(R.string.browse_up_next))

    /** Null for an unknown parent id. */
    suspend fun children(parentId: String): List<MediaItem>? = when {
        parentId == ROOT -> listOf(
            folder(QUEUE, context.getString(R.string.browse_up_next)),
            folder(DOWNLOADS, context.getString(R.string.browse_downloads)),
            folder(PODCASTS, context.getString(R.string.browse_podcasts)),
        )

        parentId == RECENT -> resolver.resolve(db.playbackDao().queueIds().take(1))

        parentId == QUEUE -> resolver.resolve(db.playbackDao().queueIds())

        parentId == DOWNLOADS -> resolver.resolve(db.downloadDao().doneEpisodeIds())

        parentId == PODCASTS -> db.podcastDao().all().filter { !it.gone }.map { p ->
            folder("$PODCAST_PREFIX${p.id}", p.title ?: p.feedUrl, p.imageUrl, MediaMetadata.MEDIA_TYPE_PODCAST)
        }

        parentId.startsWith(PODCAST_PREFIX) -> parentId.removePrefix(PODCAST_PREFIX).toLongOrNull()?.let { id ->
            resolver.resolve(db.episodeDao().forPodcast(id).take(EPISODES_PER_PODCAST).map { it.id })
        }

        else -> null
    }

    /** A single item by id: an episode, or one of the folders. */
    suspend fun item(mediaId: String): MediaItem? =
        mediaId.toLongOrNull()?.let { resolver.resolve(listOf(it)).firstOrNull() }
            ?: children(ROOT)?.firstOrNull { it.mediaId == mediaId }
            ?: children(PODCASTS)?.takeIf { mediaId.startsWith(PODCAST_PREFIX) }?.firstOrNull { it.mediaId == mediaId }

    private fun folder(
        id: String,
        title: String,
        artwork: String? = null,
        type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS,
    ): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtworkUri(artwork?.toUri())
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(type)
                .build(),
        )
        .build()

    companion object {
        const val ROOT = "root"
        const val RECENT = "recent"
        const val QUEUE = "queue"
        const val DOWNLOADS = "downloads"
        const val PODCASTS = "podcasts"
        const val PODCAST_PREFIX = "podcast:"

        /** Lists in a car stay short; Auto also caps what it shows. */
        const val EPISODES_PER_PODCAST = 50
    }
}
