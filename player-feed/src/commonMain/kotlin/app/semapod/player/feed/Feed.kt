/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed

/** A parsed podcast feed. Everything optional, because real feeds omit almost anything. */
data class Feed(
    val title: String?,
    val link: String?,
    val description: String?,
    val language: String?,
    val author: String?,
    val ownerName: String?,
    val imageUrl: String?,
    val explicit: Boolean?,
    /** itunes:type: "episodic" or "serial". */
    val type: String?,
    val complete: Boolean,
    val categories: List<String>,
    /** itunes:new-feed-url: the publisher moved the feed; subscriptions should follow (S1-04). */
    val newFeedUrl: String?,
    /** atom:link rel="self". */
    val selfUrl: String?,
    /** atom:link rel="next" (RFC 5005 paged feeds). */
    val nextPageUrl: String?,
    /** podcast:guid: stable across hosts and URL changes. */
    val podcastGuid: String?,
    /** podcast:locked: the publisher forbids importing the feed to another host (not relevant for playback). */
    val locked: Boolean?,
    val medium: String?,
    val funding: List<Funding>,
    val persons: List<Person>,
    val episodes: List<FeedEpisode>,
    /** podcast:podroll: other podcasts the publisher recommends. */
    val podroll: List<RemotePodcast> = emptyList(),
    val license: License? = null,
)

data class FeedEpisode(
    /** The item's <guid>, or null if missing. Use [stableId] as the key. */
    val guid: String?,
    val title: String?,
    /** Short plain summary (itunes:subtitle / itunes:summary / description). */
    val summary: String?,
    /** Show notes as HTML (content:encoded, else description). Sanitise before display. */
    val contentHtml: String?,
    val link: String?,
    val pubDateEpochMs: Long?,
    val enclosure: Enclosure?,
    val durationSeconds: Long?,
    val season: Int?,
    val episode: Int?,
    /** itunes:episodeType: "full", "trailer" or "bonus". */
    val episodeType: String?,
    val explicit: Boolean?,
    val imageUrl: String?,
    val transcripts: List<Transcript>,
    val chapters: ChaptersRef?,
    val persons: List<Person>,
    val soundbites: List<Soundbite>,
    /** Podlove Simple Chapters (`psc:chapters`), inline in the item; sorted by start. */
    val inlineChapters: List<InlineChapter> = emptyList(),
    /** podcast:socialInteract: the post under which listeners discuss the episode. */
    val commentsUrl: String? = null,
) {
    /** Identity for de-duplication across refreshes: guid, else enclosure URL, else link, else title + date. */
    val stableId: String
        get() = guid?.takeIf { it.isNotBlank() }
            ?: enclosure?.url
            ?: link
            ?: "${title.orEmpty()}@${pubDateEpochMs ?: 0}"
}

data class Enclosure(val url: String, val lengthBytes: Long?, val mimeType: String?)

/** podcast:transcript. [type] e.g. "text/vtt", "application/x-subrip", "application/json", "text/html". */
data class Transcript(val url: String, val type: String?, val language: String?, val rel: String?)

/** podcast:chapters: a JSON chapters file (S1-07 parses it). */
data class ChaptersRef(val url: String, val type: String?)

/** One `psc:chapter`: start as normal play time (`HH:MM:SS.mmm`, `MM:SS`, `SS`), title, optional link/image. */
data class InlineChapter(val startMs: Long, val title: String, val href: String?, val imageUrl: String?)

/** podcast:person. Feeds S4's people wiki and S3's diarization speaker count. */
data class Person(val name: String, val role: String?, val group: String?, val imageUrl: String?, val href: String?)

data class Soundbite(val startSeconds: Double, val durationSeconds: Double, val title: String?)

/** podcast:remoteItem naming a whole podcast. [guid] alone can't be opened: only a directory knows its feed. */
data class RemotePodcast(val feedUrl: String?, val guid: String?, val title: String?)

/** podcast:license: an SPDX-like id ("cc-by-4.0") or the publisher's wording, and where to read it. */
data class License(val name: String, val url: String?)

data class Funding(val url: String, val title: String?)

/** Parse output: the feed plus anything we had to recover from (logged, never shown to users). */
data class FeedParseResult(val feed: Feed, val encoding: String, val warnings: List<String>)

class FeedParseException(message: String) : Exception(message)
