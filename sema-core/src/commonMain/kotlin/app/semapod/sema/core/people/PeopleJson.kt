/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Feed persons (`episode.personsJson`, `podcast.personsJson`) and a name's options as stored JSON (S4-06a). */
object PeopleJson {
    fun encodePersons(persons: List<FeedPerson>): String? = persons.takeIf { it.isNotEmpty() }?.let {
        buildJsonArray {
            it.forEach { p ->
                addJsonObject {
                    put("name", p.name)
                    p.role?.let { r -> put("role", r) }
                    p.imageUrl?.let { u -> put("img", u) }
                    p.href?.let { h -> put("href", h) }
                }
            }
        }.toString()
    }

    fun decodePersons(json: String?): List<FeedPerson> = objects(json).mapNotNull { o ->
        o.string("name")?.let { FeedPerson(it, o.string("role"), o.string("img"), o.string("href")) }
    }

    fun encodeOptions(options: List<WikiHuman>): String = buildJsonArray {
        options.forEach { h ->
            addJsonObject {
                put("qid", h.qid)
                put("label", h.label)
                h.description?.let { put("description", it) }
            }
        }
    }.toString()

    fun decodeOptions(json: String?): List<WikiHuman> = objects(json).mapNotNull { o ->
        val qid = o.string("qid") ?: return@mapNotNull null
        WikiHuman(qid, o.string("label") ?: qid, description = o.string("description"))
    }

    private fun objects(json: String?): List<JsonObject> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            (Json.parseToJsonElement(json) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        } catch (_: SerializationException) {
            emptyList()
        }
    }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
}
