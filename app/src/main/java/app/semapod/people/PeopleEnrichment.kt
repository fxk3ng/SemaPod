/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.people

import android.util.Log
import app.semapod.player.discovery.PersonAppearances
import app.semapod.player.discovery.PersonProfile
import app.semapod.player.discovery.PersonSources
import app.semapod.player.discovery.PodcastIndex
import app.semapod.player.discovery.PodcastIndexException
import app.semapod.player.discovery.ShowAppearances
import app.semapod.player.discovery.WikiProfiles
import app.semapod.player.feed.opml.OpmlParser
import app.semapod.sema.data.people.PeopleDao
import app.semapod.sema.data.people.PersonPodcastsEntity
import app.semapod.sema.data.people.PersonProfileEntity

/**
 * S5-19/20: what the person page shows beyond Wikidata's description: the name's shows on Podcast Index, and a
 * matched person's Wikipedia intro, Wikidata facts, books, research and albums. Each source is optional; a failed
 * one leaves its part out until the next refresh. Results are kept as long as the wiki facts.
 */
class PeopleEnrichment(
    private val index: PodcastIndex? = null,
    private val profiles: WikiProfiles? = null,
    private val sources: PersonSources? = null,
) {
    /** Whether profiles are built at all (false in tests and builds without the sources). */
    val wanted: Boolean get() = profiles != null

    /** The cached shows, or fresh ones from Podcast Index; null without Podcast Index or when it fails. */
    suspend fun podcasts(dao: PeopleDao, nameKey: String, name: String, now: Long): ShowAppearances? {
        val cached = dao.podcasts(nameKey)?.takeIf { now - it.fetchedAtMs < PeopleDao.FRESH_MS }
        return cached?.let { ShowAppearances.decode(it.json) }
            ?: index?.let { fetchPodcasts(it, dao, nameKey, name, now) }
    }

    private suspend fun fetchPodcasts(
        index: PodcastIndex,
        dao: PeopleDao,
        nameKey: String,
        name: String,
        now: Long,
    ): ShowAppearances? = try {
        PersonAppearances.of(name, index.episodesByPerson(name, SEARCH_MAX)).also {
            dao.upsertPodcasts(PersonPodcastsEntity(nameKey, it.encode(), now))
        }
    } catch (e: PodcastIndexException) {
        Log.i(TAG, "podcast index lookup failed (${e.kind})")
        null
    }

    /** Builds and stores the profile of [qid]; [lang] and [title] name its Wikipedia article, if any. */
    suspend fun profile(dao: PeopleDao, qid: String, langs: List<String>, lang: String?, title: String?, now: Long) {
        val wiki = profiles ?: return
        try {
            val facts = wiki.profile(qid, langs)
            val intro = if (lang != null && title != null) wiki.intro(lang, title) else null
            val profile = PersonProfile(
                intro = intro,
                introLang = lang.takeIf { intro != null },
                introTitle = title.takeIf { intro != null },
                facts = facts?.facts ?: return,
                books = facts.openLibraryId?.let { id -> optional { sources?.books(id) } }.orEmpty(),
                research = optional { sources?.research(facts.orcid, facts.openAlexId) },
                albums = facts.musicBrainzId?.let { id -> optional { sources?.albums(id) } }.orEmpty(),
            )
            dao.upsertProfile(PersonProfileEntity(qid, profile.encode(), now))
        } catch (e: PodcastIndexException) {
            Log.i(TAG, "profile fetch failed (${e.kind})")
        }
    }

    /** One source failing leaves its part out; the others still show. */
    private suspend fun <T> optional(fetch: suspend () -> T?): T? = try {
        fetch()
    } catch (e: PodcastIndexException) {
        Log.i(TAG, "source failed (${e.kind})")
        null
    }

    private companion object {
        const val TAG = "People"

        /** Podcast Index returns a lower bound per show; enough pages to see who hosts what. */
        const val SEARCH_MAX = 60
    }
}

/** Two feed addresses for the same feed (scheme, host case, trailing slash). */
internal fun sameFeed(a: String?, b: String?): Boolean {
    if (a == null || b == null) return false
    return (OpmlParser.normaliseFeedUrl(a) ?: a) == (OpmlParser.normaliseFeedUrl(b) ?: b)
}
