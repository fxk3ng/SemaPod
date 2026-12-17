/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.sem.Utterance
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** The listener says who speaks at [at] (ms): [name], or with null that SemaPod shouldn't name them. */
data class SpeakerChoice(val name: String?, val at: List<Long>)

/**
 * S3-03d: the listener's names for an episode's speakers (artifact [KEY], kept when the episode is analysed again).
 * A choice is tied to moments of the episode, not to the diarizer's ids: "S2" may be another voice after the next
 * analysis, what is said at 12:04 is still said by the same person.
 */
object SpeakerChoices {
    const val KEY = "names_user"
    private const val ANCHORS = 5

    /** [choices] with [speakerId] now named [name] (null: leave unnamed). */
    fun choose(
        choices: List<SpeakerChoice>,
        utterances: List<Utterance>,
        speakerId: String,
        name: String?,
    ): List<SpeakerChoice> {
        val at = utterances.filter { it.speakerId == speakerId }.sortedByDescending { it.endMs - it.startMs }
            .take(ANCHORS).map { (it.startMs + it.endMs) / 2 }.sorted()
        val others = undo(choices, utterances, speakerId)
        return if (at.isEmpty()) others else others + SpeakerChoice(name?.trim(), at)
    }

    /** [choices] without the one for [speakerId]: SemaPod decides again. */
    fun undo(choices: List<SpeakerChoice>, utterances: List<Utterance>, speakerId: String): List<SpeakerChoice> =
        choices.filter { speakerOf(it, utterances) != speakerId }

    /** Speaker id → chosen name, or null for "leave unnamed". */
    fun resolve(choices: List<SpeakerChoice>, utterances: List<Utterance>): Map<String, String?> =
        choices.mapNotNull { c -> speakerOf(c, utterances)?.let { it to c.name } }.toMap()

    /** Who speaks at more than half of the choice's moments; nobody when the new analysis splits them up. */
    private fun speakerOf(choice: SpeakerChoice, utterances: List<Utterance>): String? {
        val speakers = choice.at.mapNotNull { t ->
            utterances.firstOrNull { t >= it.startMs && t < it.endMs }?.speakerId
        }
        return speakers.groupingBy { it }.eachCount().entries.firstOrNull { it.value * 2 > choice.at.size }?.key
    }

    fun encode(choices: List<SpeakerChoice>): String = JsonArray(
        choices.map { c ->
            JsonObject(
                mapOf(
                    "name" to (c.name?.let(::JsonPrimitive) ?: JsonNull),
                    "at" to JsonArray(c.at.map(::JsonPrimitive)),
                ),
            )
        },
    ).toString()

    fun decode(text: String?): List<SpeakerChoice> = text?.let {
        runCatching {
            Json.parseToJsonElement(it).jsonArray.map { e ->
                val o = e.jsonObject
                SpeakerChoice(
                    o["name"]?.jsonPrimitive?.contentOrNull,
                    o.getValue("at").jsonArray.map { t -> t.jsonPrimitive.long },
                )
            }
        }.getOrNull()
    }.orEmpty()
}
