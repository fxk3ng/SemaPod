/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.LlmRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** What the plausibility check can ask beyond the name (S4-06b); bound by the app to Wikimedia and the LLM. */
interface PeopleEvidence {
    /** Q-ids the show's own Wikidata item names as presenter, creator or author; empty when it has no item. */
    suspend fun presenters(podcastTitle: String): Set<String>

    /** Q-ids of the Wikipedia articles that mention both [name] and [other]. */
    suspend fun coMentioned(name: String, other: String): Set<String>

    /** Occupations (P106) per Q-id. */
    suspend fun occupations(qids: List<String>): Map<String, Set<String>>

    /** The on-device LLM's answer, or null when there is none (or it declined). */
    suspend fun ask(request: LlmRequest): String?
}

/** Where a person was looked up: the show and the episode. */
data class PersonContext(
    val podcastTitle: String?,
    val episodeTitle: String?,
    val notes: String?,
    /** The episode's other hosts and guests: someone named next to them in Wikipedia is the one meant. */
    val others: List<String>,
    /** The show's language (feed `language`), for routing the LLM. */
    val language: String? = null,
)

/** Which namesake, and what settled it. */
data class Plausible(val qid: String, val evidence: PersonPlausibility.Evidence)

/**
 * Tells namesakes apart when the name and the description words aren't enough ([PersonMatcher] answered
 * ambiguous): the Stefan Kunze who podcasts with Wolfram M. Seidel, not the politician, the chemist or the rower.
 * Cheapest evidence first, and only one namesake may fit each test:
 * 1. the show's Wikidata item names them as presenter (P371), creator (P170) or author (P50);
 * 2. a Wikipedia article names them together with another person of the episode, or with the show;
 * 3. hosts only: they are the one namesake whose occupation is in media (journalist, podcaster, presenter, …);
 * 4. guests only: the on-device LLM picks from the options, given the episode's title and notes (or says none), and
 *    picks the same one with the options in reverse order. It made an American football player of a host whose
 *    podcast is about podcasting (S5-59); a host no other test finds is for the listener to pick.
 */
class PersonPlausibility(private val evidence: PeopleEvidence) {
    enum class Evidence { PRESENTER, CO_MENTION, OCCUPATION, LLM }

    suspend fun decide(name: String, role: PersonRole, options: List<WikiHuman>, ctx: PersonContext): Plausible? {
        val ids = options.map { it.qid }
        val steps = listOf<suspend () -> Plausible?>(
            { presenter(ids, ctx) },
            { coMention(name, ids, ctx) },
            { if (role == PersonRole.HOST) occupation(ids) else null },
            { if (role == PersonRole.GUEST) llm(name, role, options, ctx) else null },
        )
        var found: Plausible? = null
        if (ids.isNotEmpty()) for (step in steps) if (found == null) found = step()
        return found
    }

    private suspend fun presenter(ids: List<String>, ctx: PersonContext): Plausible? =
        ctx.podcastTitle?.takeIf { it.isNotBlank() }
            ?.let { single(ids, evidence.presenters(it)) }
            ?.let { Plausible(it, Evidence.PRESENTER) }

    private suspend fun coMention(name: String, ids: List<String>, ctx: PersonContext): Plausible? {
        val partners = (ctx.others + listOfNotNull(ctx.podcastTitle))
            .filter { it.isNotBlank() && PersonNames.key(it) != PersonNames.key(name) }
            .distinctBy(PersonNames::key)
            .take(MAX_CO_MENTION_QUERIES)
        var found: String? = null
        for (other in partners) if (found == null) found = single(ids, evidence.coMentioned(name, other))
        return found?.let { Plausible(it, Evidence.CO_MENTION) }
    }

    private suspend fun occupation(ids: List<String>): Plausible? {
        val media = evidence.occupations(ids).filterValues { jobs -> jobs.any { it in MEDIA_OCCUPATIONS } }.keys
        return single(ids, media)?.let { Plausible(it, Evidence.OCCUPATION) }
    }

    private suspend fun llm(name: String, role: PersonRole, options: List<WikiHuman>, ctx: PersonContext): Plausible? {
        val first = pick(name, role, options, ctx) ?: return null
        val same = options.size == 1 || pick(name, role, options.reversed(), ctx) == first
        return if (same) Plausible(first, Evidence.LLM) else null
    }

    private suspend fun pick(name: String, role: PersonRole, options: List<WikiHuman>, ctx: PersonContext) =
        evidence.ask(PersonPrompt.request(name, role, options, ctx))?.let { PersonPrompt.parse(it, options) }

    private fun single(ids: List<String>, fitting: Set<String>): String? = ids.filter { it in fitting }.singleOrNull()

    companion object {
        /** Podcast (Q24634210): the class a show's item is an instance of. */
        const val PODCAST = "Q24634210"

        /** Presenter, creator, author: the properties of a show's item that name its hosts. */
        val PRESENTER_PROPERTIES = listOf("P371", "P170", "P50")
        const val OCCUPATION = "P106"

        /** Occupations of people who host podcasts. */
        val MEDIA_OCCUPATIONS = setOf(
            "Q1930187", // journalist
            "Q15077007", // podcaster
            "Q17125263", // YouTuber
            "Q4110598", // vlogger
            "Q8246794", // blogger
            "Q947873", // television presenter
            "Q13590141", // presenter
            "Q2722764", // radio personality
            "Q1086863", // columnist
            "Q245068", // comedian
            "Q4220892", // film critic
            "Q1607826", // editor
            "Q11774202", // essayist
            "Q36180", // writer
            "Q482980", // author
        )

        /** Co-mention searches per person: the other people first, then the show. */
        const val MAX_CO_MENTION_QUERIES = 3
    }
}

/** The LLM's last-resort pick: options numbered from 1, 0 for none of them. */
object PersonPrompt {
    fun request(name: String, role: PersonRole, options: List<WikiHuman>, ctx: PersonContext): LlmRequest {
        val who = if (role == PersonRole.HOST) "a host" else "a guest"
        val listed = options.mapIndexed { i, h -> "${i + 1}. ${h.label}: ${h.description ?: "no description"}" }
        val prompt = buildString {
            appendLine("Podcast: ${ctx.podcastTitle.orEmpty()}")
            appendLine("Episode: ${ctx.episodeTitle.orEmpty()}")
            appendLine("Show notes: ${ctx.notes.orEmpty().take(NOTES_CHARS)}")
            if (ctx.others.isNotEmpty()) appendLine("Also in the episode: ${ctx.others.joinToString(", ")}")
            appendLine()
            appendLine("\"$name\" is $who of this episode. Which of these people is it?")
            listed.forEach(::appendLine)
            append("Answer with the number, or 0 if none of them fits or you cannot tell.")
        }
        return LlmRequest(
            prompt = prompt,
            system = SYSTEM,
            maxOutputTokens = MAX_OUTPUT,
            temperature = 0f,
            jsonSchema = SCHEMA,
            language = ctx.language?.let { runCatching { LanguageTag.of(it) }.getOrNull() },
        )
    }

    /** The chosen option's Q-id; null for 0, an out-of-range number or an answer that isn't one. */
    fun parse(answer: String, options: List<WikiHuman>): String? {
        val text = answer.trim()
        val n = runCatching { (Json.parseToJsonElement(text) as JsonObject)["choice"]?.jsonPrimitive?.intOrNull }
            .getOrNull() ?: NUMBER.find(text)?.value?.toIntOrNull()
        return n?.takeIf { it in 1..options.size }?.let { options[it - 1].qid }
    }

    private const val NOTES_CHARS = 1200
    private const val MAX_OUTPUT = 16
    private val NUMBER = Regex("""\b\d+\b""")
    private const val SYSTEM =
        "You identify people in podcasts. Pick only when the episode clearly fits one option; otherwise answer 0."
    private const val SCHEMA = """{"type":"object","properties":{"choice":{"type":"integer"}},"required":["choice"]}"""
}
