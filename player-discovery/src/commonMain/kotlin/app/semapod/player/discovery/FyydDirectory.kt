/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/** fyyd.de, a podcast directory from Germany; its search API (api.fyyd.de/0.2) needs no key. */
class FyydDirectory(
    private val transport: HttpTransport,
    private val userAgent: String,
    private val baseUrl: String = BASE_URL,
) : PodcastDirectory {
    override suspend fun search(term: String, max: Int): List<IndexPodcast> {
        val url = "${baseUrl}search/podcast?term=${encodeQueryValue(term)}&count=${max.coerceIn(1, MAX)}"
        val body = transport.getJson(url, userAgent, "fyyd")
        if ((body["status"] as? JsonPrimitive)?.content != "1") {
            val msg = (body["msg"] as? JsonPrimitive)?.content.orEmpty()
            throw PodcastIndexException(PodcastIndexException.Kind.API, "fyyd: $msg")
        }
        return (body["data"] as? JsonArray).orEmpty().mapNotNull { e ->
            try {
                directoryJson.decodeFromJsonElement<FyydPodcast>(e).toModel()
            } catch (_: SerializationException) {
                null // one odd entry shouldn't hide the rest
            }
        }
    }

    companion object {
        const val BASE_URL = "https://api.fyyd.de/0.2/"
        private const val MAX = 50
    }
}

@Serializable
internal data class FyydPodcast(
    val id: Long = 0,
    val title: String? = null,
    val xmlURL: String? = null,
    val htmlURL: String? = null,
    val imgURL: String? = null,
    val smallImageURL: String? = null,
    val description: String? = null,
    val author: String? = null,
    val language: String? = null,
    @SerialName("episode_count") val episodeCount: Int? = null,
    /** HTTP status of fyyd's last fetch of the feed; dead feeds aren't worth subscribing to. */
    val status: Int? = null,
) {
    fun toModel(): IndexPodcast? {
        val feed = xmlURL?.takeIf { it.isNotBlank() && (status == null || status in FYYD_FEED_OK) } ?: return null
        return IndexPodcast(
            id = id,
            podcastGuid = null,
            title = title?.let(HtmlText::decode)?.trim().orEmpty().ifEmpty { feed },
            feedUrl = feed,
            link = htmlURL,
            description = description?.let(HtmlText::decode),
            author = author?.let(HtmlText::decode),
            artworkUrl = imgURL?.takeIf { it.isNotBlank() } ?: smallImageURL,
            language = language,
            explicit = null,
            episodeCount = episodeCount,
            categories = emptyList(),
            medium = null,
            lastUpdateEpochS = null,
            trendScore = null,
        )
    }
}

private val FYYD_FEED_OK = 200..399
