/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * S3-03b: who hosts one episode and who is a guest in it, as decided by [CastStage]; [why] says which evidence put
 * each of them there ([CastEvidence]).
 */
data class EpisodeCast(val hosts: List<String>, val guests: List<String>, val why: Map<String, String> = emptyMap()) {
    fun encode(): String = JsonObject(
        mapOf(
            "hosts" to JsonArray(hosts.map(::JsonPrimitive)),
            "guests" to JsonArray(guests.map(::JsonPrimitive)),
            "why" to JsonObject(why.mapValues { JsonPrimitive(it.value) }),
        ),
    ).toString()

    /** [name]'s role here, by its [PersonNames.key]; null when the cast doesn't name them. */
    fun roleOf(name: String): PersonRole? {
        val key = PersonNames.key(name)
        return when {
            hosts.any { PersonNames.key(it) == key } -> PersonRole.HOST
            guests.any { PersonNames.key(it) == key } -> PersonRole.GUEST
            else -> null
        }
    }

    /**
     * The episode's people as this cast has them, and only them: someone the rules found but the cast leaves out
     * hosts other episodes (rotating hosts) or is only talked about. A candidate keeps its picture and link; a weak
     * source becomes [PersonSource.CAST], since the cast check confirmed them, and names only the cast has join.
     * Someone who only stands where the show's titles put a guest stays a loose name until Wikidata knows them.
     */
    fun applyTo(candidates: List<PersonCandidate>): List<PersonCandidate> {
        val byKey = candidates.associateBy { it.key }
        fun person(name: String, role: PersonRole): PersonCandidate {
            val checked = if (why[name] == CastEvidence.HABIT) PersonSource.TITLE else PersonSource.CAST
            val known = byKey[PersonNames.key(name)] ?: return PersonCandidate(name, role, checked)
            return known.copy(role = role, source = if (known.source.strong) known.source else checked)
        }
        return (hosts.map { person(it, PersonRole.HOST) } + guests.map { person(it, PersonRole.GUEST) })
            .distinctBy { it.key }.take(PeopleCandidates.MAX)
    }

    companion object {
        const val KEY = "cast"
        val NOBODY = EpisodeCast(emptyList(), emptyList())

        fun decode(text: String?): EpisodeCast? = text?.let {
            runCatching {
                val o = Json.parseToJsonElement(it).jsonObject
                fun names(k: String) = o[k]?.jsonArray?.map { e -> e.jsonPrimitive.content }.orEmpty()
                val why = o["why"]?.jsonObject?.mapValues { (_, v) -> v.jsonPrimitive.content }.orEmpty()
                EpisodeCast(names("hosts"), names("guests"), why)
            }.getOrNull()
        }
    }
}

/** What the feed says about one episode, for [CastStage]. */
data class EpisodeInfo(
    val podcastId: Long,
    val show: String?,
    val title: String?,
    /** Plain text, one line per paragraph or line break of the original. */
    val notes: String?,
    val episodePersons: List<FeedPerson>,
    val podcastPersons: List<FeedPerson>,
    val author: String?,
)

interface CastSource {
    suspend fun info(episodeId: Long): EpisodeInfo?

    /** The cast of the show's other episodes, newest first, at most [limit]. */
    suspend fun recent(podcastId: Long, except: Long, limit: Int): List<EpisodeCast>

    /** The titles of the show's other episodes, newest first, at most [limit] ([TitleHabit]). */
    suspend fun titles(podcastId: Long, except: Long, limit: Int): List<String> = emptyList()
}

/** The model's reading of the title and notes, names already checked against them ([CastEvidence.resolve]). */
data class CastAnswer(val hosts: List<String>, val guests: List<String>, val mentioned: List<String>)
