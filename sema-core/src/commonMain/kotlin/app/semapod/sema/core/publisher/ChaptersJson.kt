/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToLong

/**
 * Podcasting 2.0 JSON chapters (`application/json+chapters`, spec v1.2): `{"version", "chapters": [{startTime,
 * endTime?, title, img?, url?, toc?}]}`. Times are seconds (floats). Lenient: times as strings, missing titles
 * on hidden (toc=false) chapters, a bare top-level array.
 */
object ChaptersJson {
    private val json = Json { isLenient = true }

    fun parse(text: String): List<Chapter> {
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: IllegalArgumentException) {
            throw PublisherFormatException("chapters JSON: ${e.message}", e)
        }
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> root["chapters"] as? JsonArray
            else -> null
        } ?: throw PublisherFormatException("chapters JSON: no \"chapters\" array")
        return array.mapNotNull { (it as? JsonObject)?.toChapter() }.normalised()
    }

    /** Null without a start time, or for a listed chapter without a title. */
    private fun JsonObject.toChapter(): Chapter? {
        val start = seconds("startTime")
        val toc = (this["toc"] as? JsonPrimitive)?.booleanOrNull ?: true
        val title = string("title") ?: "".takeIf { !toc }
        if (start == null || title == null) return null
        return Chapter(
            startMs = start,
            endMs = seconds("endTime"),
            // Hidden chapters may have no title; keep them (artwork/links) under a placeholder the UI won't list.
            title = title.ifBlank { HIDDEN_TITLE },
            source = ChapterSource.PUBLISHER,
            url = string("url"),
            imageUrl = string("img"),
            toc = toc,
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.seconds(key: String): Long? {
        val e: JsonElement = this[key] ?: return null
        val s = (e as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.trim()?.toDoubleOrNull() }
        return s?.takeIf { it.isFinite() && it >= 0 }?.let { (it * MS_PER_S).roundToLong() }
    }

    internal const val HIDDEN_TITLE = "—"
    private const val MS_PER_S = 1000.0
}
