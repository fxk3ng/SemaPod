/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

/**
 * Podcast Index (podcastindex.org) API key pair, from secrets.properties via BuildConfig (CLAUDE.md rule 4).
 * [toString] is redacted so the pair never ends up in logs or crash text.
 */
class PodcastIndexCredentials(val apiKey: String, val apiSecret: String) {
    val isComplete: Boolean get() = apiKey.isNotBlank() && apiSecret.isNotBlank()

    override fun toString() = "PodcastIndexCredentials(apiKey=***, apiSecret=***)"
}

/** Directory search. Only search terms, names and GUIDs go to the API: nothing about the user (rule 1). */
interface PodcastIndex {
    suspend fun search(term: String, max: Int = DEFAULT_MAX): List<IndexPodcast>

    /** [language] e.g. "de" or "en,de"; [categories] are Podcast Index category names or ids. */
    suspend fun trending(
        max: Int = DEFAULT_MAX,
        language: String? = null,
        categories: List<String> = emptyList(),
        sinceEpochS: Long? = null,
    ): List<IndexPodcast>

    /** Episodes where [name] appears as a podcast:person, or in title/description (Podcast Index semantics). */
    suspend fun episodesByPerson(name: String, max: Int = DEFAULT_MAX): List<IndexEpisode>

    /** By podcast:guid; null when the index doesn't know it. */
    suspend fun podcastByGuid(guid: String): IndexPodcast?

    companion object {
        const val DEFAULT_MAX = 25
        const val MAX_RESULTS = 1000

        /**
         * Null without complete credentials: callers hide discovery (search, trending, people lookup) instead of
         * failing. The app still works with feed URLs and OPML (S1-04).
         */
        fun create(
            credentials: PodcastIndexCredentials?,
            transport: HttpTransport,
            userAgent: String,
            nowEpochS: () -> Long = ::systemEpochSeconds,
        ): PodcastIndex? = credentials?.takeIf {
            it.isComplete
        }?.let { PodcastIndexClient(it, transport, userAgent, nowEpochS) }
    }
}

data class IndexPodcast(
    val id: Long,
    val podcastGuid: String?,
    val title: String,
    val feedUrl: String,
    val link: String?,
    val description: String?,
    val author: String?,
    val artworkUrl: String?,
    val language: String?,
    val explicit: Boolean?,
    val episodeCount: Int?,
    val categories: List<String>,
    val medium: String?,
    val lastUpdateEpochS: Long?,
    val trendScore: Int?,
)

data class IndexEpisode(
    val id: Long,
    val title: String,
    val guid: String?,
    val publishedEpochS: Long?,
    val enclosureUrl: String?,
    val enclosureType: String?,
    val durationS: Long?,
    val imageUrl: String?,
    val feedId: Long?,
    val feedTitle: String?,
    val feedUrl: String?,
    val podcastGuid: String?,
    /** S5-19: the show notes (100 words without full text), the show's author and image. */
    val description: String? = null,
    val feedAuthor: String? = null,
    val feedImage: String? = null,
)

class PodcastIndexException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
    /** The HTTP status, when there was an answer. */
    val status: Int? = null,
    /** How long the server asks to wait. */
    val retryAfterS: Long? = null,
) : Exception(message, cause) {
    enum class Kind { AUTH, RATE_LIMITED, HTTP, PARSE, NETWORK, API }
}
