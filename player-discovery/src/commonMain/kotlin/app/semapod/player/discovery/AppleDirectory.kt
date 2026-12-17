/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Apple's iTunes Search API (no key; about 20 requests a minute). [country] is the store to rank in (ISO 3166
 * alpha-2, e.g. "DE"): German shows rank low in the default US store. Only the term and the country go out.
 */
class AppleDirectory(
    private val transport: HttpTransport,
    private val userAgent: String,
    private val country: String?,
    private val baseUrl: String = BASE_URL,
) : PodcastDirectory {
    override suspend fun search(term: String, max: Int): List<IndexPodcast> {
        val store = country?.takeIf { it.length == 2 && it.all(Char::isLetter) }?.let { "&country=$it" }.orEmpty()
        val url = "${baseUrl}search?media=podcast&entity=podcast&limit=${max.coerceIn(1, MAX)}$store" +
            "&term=${encodeQueryValue(term)}"
        val body = transport.getJson(url, userAgent, "apple")
        return (body["results"] as? JsonArray).orEmpty().mapNotNull { e ->
            try {
                directoryJson.decodeFromJsonElement<AppleResult>(e).toModel()
            } catch (_: SerializationException) {
                null
            }
        }
    }

    companion object {
        const val BASE_URL = "https://itunes.apple.com/"
        private const val MAX = 200
    }
}

@Serializable
internal data class AppleResult(
    val kind: String? = null,
    val collectionId: Long = 0,
    val collectionName: String? = null,
    val artistName: String? = null,
    val feedUrl: String? = null,
    val artworkUrl600: String? = null,
    val artworkUrl100: String? = null,
    val collectionExplicitness: String? = null,
    val trackCount: Int? = null,
    val genres: List<String> = emptyList(),
) {
    /** Null without a feed URL (Apple-exclusive shows): nothing to subscribe to. */
    fun toModel(): IndexPodcast? {
        val feed = feedUrl?.takeIf { it.isNotBlank() && (kind == null || kind == "podcast") } ?: return null
        return IndexPodcast(
            id = collectionId,
            podcastGuid = null,
            title = collectionName?.trim().orEmpty().ifEmpty { feed },
            feedUrl = feed,
            link = null,
            description = null,
            author = artistName,
            artworkUrl = artworkUrl600 ?: artworkUrl100,
            language = null,
            explicit = collectionExplicitness?.let { it == "explicit" },
            episodeCount = trackCount,
            categories = genres.filter { it != "Podcasts" },
            medium = null,
            lastUpdateEpochS = null,
            trendScore = null,
        )
    }
}
