/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Wire shapes. Everything optional and loosely typed: the index aggregates millions of feeds, and fields like
 * "explicit" arrive as bool or 0/1 and "categories" as an object or null.
 */
@Serializable
internal data class FeedDto(
    val id: Long = 0,
    val podcastGuid: String? = null,
    val title: String? = null,
    val url: String? = null,
    val originalUrl: String? = null,
    val link: String? = null,
    val description: String? = null,
    val author: String? = null,
    val ownerName: String? = null,
    val image: String? = null,
    val artwork: String? = null,
    val language: String? = null,
    val explicit: JsonElement? = null,
    val episodeCount: Int? = null,
    val categories: JsonElement? = null,
    val medium: String? = null,
    val lastUpdateTime: Long? = null,
    val newestItemPublishTime: Long? = null,
    val trendScore: Int? = null,
) {
    /** Null without a feed URL: nothing to subscribe to. */
    fun toModel(): IndexPodcast? {
        val feedUrl = url?.takeIf { it.isNotBlank() } ?: originalUrl?.takeIf { it.isNotBlank() } ?: return null
        return IndexPodcast(
            id = id,
            podcastGuid = podcastGuid?.takeIf { it.isNotBlank() },
            title = title?.trim().orEmpty().ifEmpty { feedUrl },
            feedUrl = feedUrl,
            link = link?.takeIf { it.isNotBlank() },
            description = description?.takeIf { it.isNotBlank() },
            author = author?.takeIf { it.isNotBlank() } ?: ownerName?.takeIf { it.isNotBlank() },
            artworkUrl = artwork?.takeIf { it.isNotBlank() } ?: image?.takeIf { it.isNotBlank() },
            language = language?.takeIf { it.isNotBlank() },
            explicit = explicit.asFlag(),
            episodeCount = episodeCount,
            categories = (categories as? JsonObject)?.values?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
            medium = medium,
            lastUpdateEpochS = (newestItemPublishTime ?: lastUpdateTime)?.takeIf { it > 0 },
            trendScore = trendScore,
        )
    }
}

@Serializable
internal data class EpisodeDto(
    val id: Long = 0,
    val title: String? = null,
    val guid: String? = null,
    val datePublished: Long? = null,
    val enclosureUrl: String? = null,
    val enclosureType: String? = null,
    val duration: Long? = null,
    val image: String? = null,
    val feedImage: String? = null,
    val feedId: Long? = null,
    val feedTitle: String? = null,
    val feedUrl: String? = null,
    val podcastGuid: String? = null,
    val description: String? = null,
    val feedAuthor: String? = null,
) {
    fun toModel(): IndexEpisode? {
        val t = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return IndexEpisode(
            id = id,
            title = t,
            guid = guid,
            publishedEpochS = datePublished?.takeIf { it > 0 },
            enclosureUrl = enclosureUrl?.takeIf { it.isNotBlank() },
            enclosureType = enclosureType,
            durationS = duration?.takeIf { it > 0 },
            imageUrl = image?.takeIf { it.isNotBlank() } ?: feedImage?.takeIf { it.isNotBlank() },
            feedId = feedId,
            feedTitle = feedTitle,
            feedUrl = feedUrl,
            podcastGuid = podcastGuid,
            description = description,
            feedAuthor = feedAuthor,
            feedImage = feedImage?.takeIf { it.isNotBlank() },
        )
    }
}

/** true/false, 1/0, "true"/"yes". */
internal fun JsonElement?.asFlag(): Boolean? {
    val p = this as? JsonPrimitive ?: return null
    return p.booleanOrNull ?: p.intOrNull?.let { it != 0 } ?: when (p.content.lowercase()) {
        "yes", "true" -> true
        "no", "false" -> false
        else -> null
    }
}
