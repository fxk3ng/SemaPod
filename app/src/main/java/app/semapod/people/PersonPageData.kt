/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.people

import app.semapod.player.feed.opml.OpmlParser
import app.semapod.sema.core.people.InTheirWords
import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.people.SpokenPart
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.SemStore
import app.semapod.ui.transcript.TranscriptViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** S5-20: what the person page reads; all from the database, the lookups run in [PeopleRepository]. */
class PersonPageData @Inject constructor(private val db: SemaPodDatabase) {
    private val dao get() = db.peopleDao()
    private val store = SemStore(db.semDao())

    fun person(episodeId: Long, nameKey: String) = dao.observePerson(episodeId, nameKey)

    fun profile(qid: String) = dao.observeProfile(qid)

    fun podcasts(nameKey: String) = dao.observePodcasts(nameKey)

    /** Other episodes in the library with the same person. */
    fun appearances(qid: String?, nameKey: String, exceptEpisodeId: Long) =
        dao.observeAppearances(qid, nameKey, exceptEpisodeId)

    /** S4-07: what they say in this episode; null when the analysis doesn't know their voice. */
    fun spoken(episodeId: Long, nameKey: String): Flow<SpokenPart?> = combine(
        store.observeTranscript(episodeId),
        db.publisherDao().observeSegments(episodeId),
        db.publisherDao().observeChapters(episodeId),
    ) { sem, segments, chapters ->
        InTheirWords.of(nameKey, sem, TranscriptViewModel.merge(sem, segments, chapters).chapters)
    }.distinctUntilChanged()

    /** S4-07: their talk time in each analysed episode of the library, by episode id. */
    fun talk(nameKey: String): Flow<Map<Long, Long>> = dao.observeTalk().map { all ->
        all.filter { PersonNames.key(it.label) == nameKey }.groupBy { it.episodeId }
            .mapValues { (_, rows) -> rows.sumOf { it.talkMs } }
    }.distinctUntilChanged()

    /** The library's podcasts by normalised feed URL, so the page can open the shows we have. */
    suspend fun subscribedFeeds(): Map<String, Long> = db.podcastDao().all().associate { p ->
        (OpmlParser.normaliseFeedUrl(p.feedUrl) ?: p.feedUrl) to p.id
    }
}
