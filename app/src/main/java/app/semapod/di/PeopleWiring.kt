/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.BuildConfig
import app.semapod.ai.api.CapabilityRouter
import app.semapod.people.PeopleEnrichment
import app.semapod.people.PeopleRepository
import app.semapod.people.WikiPeopleEvidence
import app.semapod.player.discovery.PersonSources
import app.semapod.player.discovery.UrlConnectionTransport
import app.semapod.player.discovery.WikiProfiles
import app.semapod.player.discovery.Wikimedia
import app.semapod.sema.core.people.CastReader
import app.semapod.sema.core.people.PersonPlausibility
import app.semapod.sema.data.SemaPodDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.Locale
import javax.inject.Singleton

/** S4-06a: the people lookup, over the same generic User-Agent as the directory search. */
@Module
@InstallIn(SingletonComponent::class)
object PeopleWiring {
    @Provides
    @Singleton
    fun people(
        db: SemaPodDatabase,
        router: CapabilityRouter,
        discovery: Discovery,
        cast: CastReader,
    ): PeopleRepository {
        val transport = UrlConnectionTransport()
        val userAgent = "SemaPod/${BuildConfig.VERSION_NAME}"
        val wiki = Wikimedia(transport, userAgent)
        val languages = { listOf(Locale.getDefault().language.lowercase(), "en").distinct() }
        // S4-06b: namesakes told apart by the show's Wikidata item, Wikipedia co-mentions, occupation, then the LLM.
        val plausibility = PersonPlausibility(WikiPeopleEvidence(wiki, router, languages))
        // S5-19/20: the person page's sources (Podcast Index needs this build's key; the rest are keyless).
        val enrich = PeopleEnrichment(
            index = discovery.podcastIndex,
            profiles = WikiProfiles(transport, userAgent),
            sources = PersonSources(transport, userAgent),
        )
        return PeopleRepository(db, wiki, cast, plausibility = plausibility, enrich = enrich)
    }
}
