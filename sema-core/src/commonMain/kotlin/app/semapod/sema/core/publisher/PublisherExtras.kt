/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** A passage the publisher marked as worth hearing (`podcast:soundbite`). */
data class Highlight(val startMs: Long, val durationMs: Long, val title: String? = null)

/** Another podcast the publisher recommends (`podcast:podroll`). */
data class RecommendedPodcast(val feedUrl: String, val title: String? = null)

/** S5-57: small Podcasting 2.0 lists as they are stored: JSON text, null when empty. Unreadable text is empty. */
object PublisherExtras {
    fun encodeHighlights(highlights: List<Highlight>): String? = highlights.takeIf { it.isNotEmpty() }?.let {
        buildJsonArray {
            it.sortedBy { h -> h.startMs }.forEach { h ->
                addJsonObject {
                    put("startMs", h.startMs)
                    put("durationMs", h.durationMs)
                    h.title?.let { t -> put("title", t) }
                }
            }
        }.toString()
    }

    fun highlights(json: String?): List<Highlight> = objects(json).mapNotNull { o ->
        val start = o.long("startMs")
        val duration = o.long("durationMs")
        if (start == null || duration == null) null else Highlight(start, duration, o.text("title"))
    }

    fun encodeRecommended(podcasts: List<RecommendedPodcast>): String? = podcasts.takeIf { it.isNotEmpty() }?.let {
        buildJsonArray {
            it.forEach { p ->
                addJsonObject {
                    put("feedUrl", p.feedUrl)
                    p.title?.let { t -> put("title", t) }
                }
            }
        }.toString()
    }

    fun recommended(json: String?): List<RecommendedPodcast> =
        objects(json).mapNotNull { o -> o.text("feedUrl")?.let { RecommendedPodcast(it, o.text("title")) } }

    private fun objects(json: String?): List<JsonObject> = try {
        (json?.let(Json::parseToJsonElement) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    } catch (_: SerializationException) {
        emptyList()
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
}
