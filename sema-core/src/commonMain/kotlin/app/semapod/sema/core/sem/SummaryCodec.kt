/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sem

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** JSON columns of the stored summary (`sem_summary.quotes`, `.chapterNotes`). */
object SummaryCodec {
    fun quotes(list: List<KeyQuote>): String = JsonArray(
        list.map {
            JsonObject(
                mapOf(
                    "s" to JsonPrimitive(it.startMs),
                    "e" to JsonPrimitive(it.endMs),
                    "spk" to JsonPrimitive(it.speakerId),
                    "t" to JsonPrimitive(it.text),
                ),
            )
        },
    ).toString()

    fun quotes(text: String): List<KeyQuote> = Json.parseToJsonElement(text).jsonArray.map {
        val o = it.jsonObject
        KeyQuote(o.long("s"), o.long("e"), o.string("spk"), o.string("t"))
    }

    fun notes(list: List<ChapterNote>): String = JsonArray(
        list.map { JsonObject(mapOf("s" to JsonPrimitive(it.startMs), "t" to JsonPrimitive(it.summary))) },
    ).toString()

    fun notes(text: String): List<ChapterNote> = Json.parseToJsonElement(text).jsonArray.map {
        ChapterNote(it.jsonObject.long("s"), it.jsonObject.string("t"))
    }

    private fun JsonObject.long(key: String) = getValue(key).jsonPrimitive.long

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
}
