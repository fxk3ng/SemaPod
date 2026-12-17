/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.library

import app.semapod.player.feed.Feed
import app.semapod.player.feed.fetch.FeedFetcher
import app.semapod.player.feed.fetch.FetchResult
import app.semapod.player.feed.opml.OpmlParser
import app.semapod.sema.data.SemaPodDatabase
import javax.inject.Inject

sealed interface PreviewResult {
    /** The podcast is in the library already. */
    data class Subscribed(val podcastId: Long) : PreviewResult

    data class Found(val feed: Feed) : PreviewResult

    data class Failed(val offline: Boolean) : PreviewResult
}

/** How a podcast looks in a list. */
data class PodcastHead(val feedUrl: String, val title: String, val author: String?, val imageUrl: String?)

/** A podcast's feed, read to look at before subscribing (S5-52): nothing is stored. */
class FeedPreview @Inject constructor(private val db: SemaPodDatabase, private val fetcher: FeedFetcher) {
    suspend fun load(rawUrl: String): PreviewResult {
        val url = OpmlParser.normaliseFeedUrl(rawUrl)
        val known = url?.let { db.podcastDao().byFeedUrl(it) }
        return when {
            url == null -> PreviewResult.Failed(offline = false)
            known != null -> PreviewResult.Subscribed(known.id)
            else -> result(fetcher.fetch(url))
        }
    }

    /** S5-57: for a list of podcasts: from the library, else from the start of its feed. Null if unreadable. */
    suspend fun head(feedUrl: String): PodcastHead? {
        val known = db.podcastDao().byFeedUrl(feedUrl)
        return if (known != null) {
            PodcastHead(feedUrl, known.title ?: feedUrl, known.author, known.imageUrl)
        } else {
            fetcher.head(feedUrl)?.let { f ->
                f.title?.let { PodcastHead(feedUrl, it, f.author ?: f.ownerName, f.imageUrl) }
            }
        }
    }

    private suspend fun result(r: FetchResult): PreviewResult = when (r) {
        is FetchResult.Updated ->
            // The feed moved: the library may have it under its new address.
            r.permanentUrl?.let { db.podcastDao().byFeedUrl(it) }?.let { PreviewResult.Subscribed(it.id) }
                ?: PreviewResult.Found(r.parsed.feed)

        is FetchResult.Failed -> PreviewResult.Failed(offline = r.kind == FetchResult.Failed.Kind.NETWORK)

        is FetchResult.NotModified -> PreviewResult.Failed(offline = false) // no validators were sent
    }
}
