/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Audio this file has and the publisher's version doesn't (dynamically inserted ads), found by [InsertionFinder].
 * [cleanMs] is where it sits on the publisher's timeline; [adStartMs]–[adEndMs] is the stretch to skip in this file
 * (from the last content word before to the first content word after, measured in the audio).
 */
data class Insertion(
    val cleanMs: Long,
    val adStartMs: Long,
    val adEndMs: Long,
    /** How far content after this point moves (offset after − offset before); negative = audio missing. */
    val shiftMs: Long,
    /** Both edges measured as words in the file (not window bounds): safe to skip automatically. */
    val converged: Boolean,
)

/**
 * Publisher time → time in this file (S2-03b). Each stretch between insertions keeps its own measured offset, so
 * a constant error in the publisher's timestamps is corrected too, not just the inserted audio.
 */
data class SyncMap(
    /** Offset (audio − publisher) before the first insertion. */
    val baseOffsetMs: Long,
    val insertions: List<Insertion>,
    /** Audio the recognizer listened to for this map, for cost tracking. */
    val probedMs: Long = 0,
) {
    fun toAudio(publisherMs: Long): Long =
        publisherMs + baseOffsetMs + insertions.filter { it.cleanMs <= publisherMs }.sumOf { it.shiftMs }

    /** The stretches to skip, in file time. */
    val ads: List<Insertion> get() = insertions.filter { it.shiftMs > 0 && it.adEndMs > it.adStartMs }

    fun encode(): String = JsonObject(
        mapOf(
            "base" to JsonPrimitive(baseOffsetMs),
            "probed" to JsonPrimitive(probedMs),
            "insertions" to JsonArray(
                insertions.map {
                    JsonObject(
                        mapOf(
                            "clean" to JsonPrimitive(it.cleanMs),
                            "start" to JsonPrimitive(it.adStartMs),
                            "end" to JsonPrimitive(it.adEndMs),
                            "shift" to JsonPrimitive(it.shiftMs),
                            "converged" to JsonPrimitive(it.converged),
                        ),
                    )
                },
            ),
        ),
    ).toString()

    companion object {
        const val ARTIFACT_KEY = "sync"
        val IDENTITY = SyncMap(0, emptyList())

        /** Null for a missing or unreadable payload (treated as "not synced yet"). */
        fun decode(payload: String?): SyncMap? = payload?.let { text ->
            runCatching {
                val o = Json.parseToJsonElement(text).jsonObject
                SyncMap(
                    baseOffsetMs = o.getValue("base").jsonPrimitive.long,
                    insertions = o.getValue("insertions").jsonArray.map { e ->
                        val i = e.jsonObject
                        Insertion(
                            cleanMs = i.getValue("clean").jsonPrimitive.long,
                            adStartMs = i.getValue("start").jsonPrimitive.long,
                            adEndMs = i.getValue("end").jsonPrimitive.long,
                            shiftMs = i.getValue("shift").jsonPrimitive.long,
                            converged = i.getValue("converged").jsonPrimitive.boolean,
                        )
                    },
                    probedMs = o["probed"]?.jsonPrimitive?.long ?: 0,
                )
            }.getOrNull()
        }
    }
}
