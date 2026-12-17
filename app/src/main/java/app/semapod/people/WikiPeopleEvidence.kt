/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.people

import android.util.Log
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.LlmRequest
import app.semapod.ai.api.NoProviderException
import app.semapod.player.discovery.Wikimedia
import app.semapod.sema.core.people.PeopleEvidence
import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.people.PersonPlausibility

/**
 * S4-06b: the plausibility check's evidence from Wikidata, Wikipedia and the on-device LLM (CLAUDE.md rule 1: only
 * names, the show's title and Q-ids go out, as search text and ids). A show's presenters are asked once per run of
 * the app; the repository's lock keeps every request sequential.
 */
class WikiPeopleEvidence(
    private val wiki: Wikimedia,
    private val router: CapabilityRouter?,
    private val languages: () -> List<String>,
) : PeopleEvidence {
    private val presenters = HashMap<String, Set<String>>()

    override suspend fun presenters(podcastTitle: String): Set<String> {
        val key = PersonNames.key(podcastTitle)
        presenters[key]?.let { return it }
        val items = wiki.search(podcastTitle, PersonPlausibility.PODCAST, ITEMS)
        val found = wiki.claims(items, PersonPlausibility.PRESENTER_PROPERTIES, languages())
            .filter { item -> item.labels.values.any { PersonNames.key(it) == key } } // the show itself, by its title
            .flatMap { it.claims.values.flatten() }
            .toSet()
        presenters[key] = found
        return found
    }

    /** The listener's Wikipedia first; English only when that one has no such article. */
    override suspend fun coMentioned(name: String, other: String): Set<String> {
        var found = emptySet<String>()
        for (lang in languages()) {
            if (found.isEmpty()) found = wiki.articlesMentioning(lang, listOf(name, other)).toSet()
        }
        return found
    }

    override suspend fun occupations(qids: List<String>): Map<String, Set<String>> =
        wiki.claims(qids, listOf(PersonPlausibility.OCCUPATION), languages())
            .associate { it.qid to it.claims[PersonPlausibility.OCCUPATION].orEmpty().toSet() }

    override suspend fun ask(request: LlmRequest): String? {
        val lang = request.language ?: LanguageTag.of(languages().first())
        return try {
            router?.withLlm(lang) { it.generate(request).text }
        } catch (e: AiUnavailableException) {
            Log.i(TAG, "no LLM for the people check (${e.reason})")
            null
        } catch (e: NoProviderException) {
            Log.i(TAG, "no LLM for the people check (${e.attempts.size} declined)")
            null
        }
    }

    private companion object {
        const val TAG = "People"
        const val ITEMS = 3
    }
}
