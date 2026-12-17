/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.people

import android.util.Log
import android.util.LruCache
import app.semapod.player.discovery.PodcastIndexException
import app.semapod.player.discovery.WikiEntity
import app.semapod.player.discovery.WikiSummary
import app.semapod.player.discovery.Wikimedia
import app.semapod.sema.core.people.CastReader
import app.semapod.sema.core.people.CastStage
import app.semapod.sema.core.people.EpisodeCast
import app.semapod.sema.core.people.PeopleJson
import app.semapod.sema.core.people.PersonCandidate
import app.semapod.sema.core.people.PersonContext
import app.semapod.sema.core.people.PersonMatch
import app.semapod.sema.core.people.PersonMatcher
import app.semapod.sema.core.people.PersonPlausibility
import app.semapod.sema.core.people.PersonRole
import app.semapod.sema.core.people.PersonSource
import app.semapod.sema.core.people.Plausible
import app.semapod.sema.core.people.WikiHuman
import app.semapod.sema.core.people.wikidataId
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.people.EpisodePersonEntity
import app.semapod.sema.data.people.EpisodePersonEntity.Status
import app.semapod.sema.data.people.PeopleDao
import app.semapod.sema.data.people.WikiPersonEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/**
 * The people of an episode and who they are on Wikidata (S4-06a). Runs only for episodes whose page was opened; what
 * the listener didn't wait for is finished afterwards (S5-58). What leaves the phone is a name, Wikidata ids and
 * article titles (rule 1), and since S5-19/20 the name to Podcast Index and the person's ids to Open Library,
 * OpenAlex and MusicBrainz (Felix, 2026-12-10). One lookup at a time.
 *
 * S5-53: what is known stays. The names come from [CastReader], with or without an analysis, and are on the page
 * before anything is looked up. A match is kept for good and holds in the whole show; only its wiki facts are
 * refreshed, and a failed or empty answer never replaces them.
 */
@Suppress("TooManyFunctions") // one episode's people: lookup, cast roles, wiki facts, profiles, shows and choices
class PeopleRepository(
    private val db: SemaPodDatabase,
    private val wiki: Wikimedia,
    private val casts: CastReader,
    private val now: () -> Long = System::currentTimeMillis,
    private val language: () -> String = { Locale.getDefault().language },
    /** S4-06b: tells namesakes apart when the matcher can't; null leaves them to the listener. */
    private val plausibility: PersonPlausibility? = null,
    /** S5-19/20: the person page's sources; each is left out when null. */
    private val enrich: PeopleEnrichment = PeopleEnrichment(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val dao: PeopleDao = db.peopleDao()
    private val mutex = Mutex()
    private var lookup: Job? = null

    /** Items already fetched to find a match: their facts need no second request. */
    private val seen = LruCache<String, WikiEntity>(SEEN)

    fun observe(episodeId: Long) = dao.observe(episodeId)

    /**
     * [resolve] for the page that just opened, before whatever another page still had to look up; that follows
     * (S5-58). Wikidata lets only some three people a minute through, and nobody keeps a page open that long.
     */
    fun lookUp(episodeId: Long): Job {
        lookup?.cancel()
        return scope.launch {
            resolve(episodeId)
            for (id in dao.unfinished(CATCH_UP)) {
                if (id == episodeId) break // still no network
                resolve(id)
            }
        }.also { lookup = it }
    }

    /** The listener asks for something themselves: that comes first. */
    private suspend fun <T> first(block: suspend () -> T): T {
        lookup?.cancelAndJoin()
        return mutex.withLock { block() }
    }

    /** Shows the episode's people, then looks up those not decided yet (or undecided for a while, or failed). */
    suspend fun resolve(episodeId: Long) {
        val cast = cast(episodeId)
        val people = cast.applyTo(casts.candidates(episodeId))
        show(episodeId, people)
        mutex.withLock {
            // Who everybody is, then what Wikipedia says about them, then the extras: requests are rationed.
            val names = people.map { it.name }
            val rows = people.mapNotNull { match(episodeId, it, names - it.name) }
            val ids = rows.filter { it.status != Status.REJECTED.name }.mapNotNull { it.qid }
            ids.forEach { ensureWiki(it) }
            rows.forEach { correctRole(episodeId, it, rolesKnown = cast.hosts.isNotEmpty()) }
            ids.forEach { ensureProfile(it) }
        }
    }

    /**
     * Who takes part: the analysis's answer; one from an older version of the rules is read again (the model's
     * answers are cached), so old analyses gain from better rules without running again.
     */
    private suspend fun cast(episodeId: Long): EpisodeCast {
        val stored = EpisodeCast.decode(db.semDao().artifact(episodeId, EpisodeCast.KEY))
        val version = db.semDao().stages(episodeId).firstOrNull { it.stage == StageId.CAST.key }?.stageVersion
        return when {
            stored == null -> casts.read(episodeId, model = false)

            version == CastStage.VERSION -> stored

            else -> try {
                casts.read(episodeId)
            } catch (_: PipelinePaused) { // the model is busy: next time
                stored
            }
        }
    }

    /** The people by name and role at once, from what is known without the network; those who left the cast go. */
    private suspend fun show(episodeId: Long, people: List<PersonCandidate>) {
        val stored = dao.people(episodeId).associateBy { it.nameKey }
        val keys = people.map { it.key }.toSet()
        stored.values.filter { it.nameKey !in keys && it.status != Status.CHOSEN.name }
            .forEach { dao.delete(episodeId, it.nameKey) }
        dao.insertNew(people.filter { it.key !in stored }.map { known(episodeId, it) })
        for (person in people) {
            val old = stored[person.key] ?: continue
            // The feed, the notes and the analysis may have learned more about the same person since.
            val role = if (old.role == PersonRole.HOST.name) old.role else person.role.name
            val row = old.copy(
                name = person.name,
                role = if (people.any { it.role == PersonRole.HOST }) person.role.name else role,
                source = person.source.name,
                imageUrl = person.imageUrl ?: old.imageUrl,
                href = person.href ?: old.href,
            )
            if (row != old) dao.upsert(row)
        }
    }

    /** [person] as another episode has them: the listener's decision, or the show's own match. */
    private suspend fun known(episodeId: Long, person: PersonCandidate): EpisodePersonEntity {
        val decided = dao.decided(person.key)
        val matched = if (decided == null) dao.matchedInShow(person.key, episodeId) else null
        return when {
            decided != null -> row(now(), episodeId, person, Status.valueOf(decided.status), decided.qid, null)
            matched != null -> row(now(), episodeId, person, Status.ACCEPTED, matched, null)
            else -> row(now(), episodeId, person, Status.FAILED, null, null)
        }
    }

    private suspend fun match(episodeId: Long, person: PersonCandidate, others: List<String>): EpisodePersonEntity? {
        val row = dao.people(episodeId).firstOrNull { it.nameKey == person.key }
        if (row == null || !open(row)) return row
        // Another episode may have settled the name since.
        val known = known(episodeId, person)
        val found = if (known.qid != null) known else search(episodeId, person, others)
        return if (found.status == Status.FAILED.name) row else found.copy(role = row.role).also { dao.upsert(it) }
    }

    /** The person page's shows also tell a host the feed and the notes don't name. */
    private suspend fun correctRole(episodeId: Long, row: EpisodePersonEntity, rolesKnown: Boolean) {
        val hosts = hostsThisShow(episodeId, row)
        if (hosts && !rolesKnown && row.role != PersonRole.HOST.name) dao.upsert(row.copy(role = PersonRole.HOST.name))
    }

    /** Still to be looked up: never a match or a listener's pick. */
    private fun open(p: EpisodePersonEntity) = when (p.status) {
        Status.FAILED.name -> true

        Status.AMBIGUOUS.name, Status.NOT_FOUND.name ->
            now() - p.resolvedAtMs > UNDECIDED_MS || p.resolvedAtMs < RULES_CHANGED_MS

        else -> false
    }

    /** The listener's pick among the options, or none of them ([qid] null). Holds for this name everywhere. */
    suspend fun choose(episodeId: Long, nameKey: String, qid: String?) = first {
        val person = dao.people(episodeId).firstOrNull { it.nameKey == nameKey } ?: return@first
        dao.upsert(
            person.copy(
                qid = qid,
                status = if (qid == null) Status.REJECTED.name else Status.CHOSEN.name,
                resolvedAtMs = now(),
            ),
        )
        if (qid != null) {
            ensureWiki(qid)
            ensureProfile(qid)
        }
    }

    /**
     * S4-07: people a listener looks for to correct a link: by name, or the one whose Wikidata id or address they
     * paste. Null when the lookup failed. Only what they typed goes out, to Wikidata.
     */
    suspend fun find(text: String): List<WikiHuman>? = first {
        try {
            val id = wikidataId(text)
            val ids = when {
                id == null -> wiki.searchHumans(text.trim())

                wiki.claims(listOf(id), listOf(INSTANCE_OF), languages()).any {
                    HUMAN in
                        it.claims[INSTANCE_OF].orEmpty()
                } -> listOf(id)

                else -> emptyList()
            }
            wiki.entities(ids, languages()).map { human(it, languages()) }
        } catch (e: PodcastIndexException) {
            Log.i(TAG, "people search failed (${e.kind})")
            null
        }
    }

    private suspend fun search(episodeId: Long, c: PersonCandidate, others: List<String>): EpisodePersonEntity = try {
        val ids = wiki.searchHumans(c.name)
        val entities = wiki.entities(ids, languages()).onEach { seen.put(it.qid, it) }
        val context = context(episodeId)
        val match = PersonMatcher.choose(c.name, entities.map { human(it, languages()) }, context).let {
            if (it == PersonMatch.NotFound && c.source == PersonSource.FEED) notHuman(c, context) else it
        }
        val plausible = (match as? PersonMatch.Ambiguous)?.let { plausible(episodeId, c, it.options, others) }
        when {
            plausible != null -> row(now(), episodeId, c, Status.ACCEPTED, plausible.qid, null).also {
                Log.i(TAG, "namesake settled by ${plausible.evidence}")
            }

            match is PersonMatch.Accepted -> row(now(), episodeId, c, Status.ACCEPTED, match.human.qid, null)

            match is PersonMatch.Ambiguous -> row(
                now(),
                episodeId,
                c,
                Status.AMBIGUOUS,
                null,
                PeopleJson.encodeOptions(match.options),
            )

            else -> row(now(), episodeId, c, Status.NOT_FOUND, null, null)
        }
    } catch (e: PodcastIndexException) {
        Log.i(TAG, "lookup failed (${e.kind})")
        row(now(), episodeId, c, Status.FAILED, null, null)
    }

    /**
     * S5-74: a name the feed lists that is nobody on Wikidata may be an organisation hosting the show ("Software
     * Freedom Conservancy"). Only feed names: a name spotted in the notes is a person or nothing. The matcher's rules
     * hold (exact label or alias); humans were searched already, and an item without an article has no page to show.
     */
    private suspend fun notHuman(c: PersonCandidate, context: String): PersonMatch {
        val ids = wiki.searchItems(c.name)
        if (ids.isEmpty()) return PersonMatch.NotFound
        val humans = wiki.claims(ids, listOf(INSTANCE_OF), languages())
            .filter { HUMAN in it.claims[INSTANCE_OF].orEmpty() }.map { it.qid }.toSet()
        val items = wiki.entities(ids - humans, languages()).onEach { seen.put(it.qid, it) }
            .map { human(it, languages()) }.filter { it.sitelinks > 0 }
        return PersonMatcher.choose(c.name, items, context)
    }

    /** A failed request leaves the choice to the listener rather than failing the whole lookup. */
    private suspend fun plausible(
        episodeId: Long,
        c: PersonCandidate,
        options: List<WikiHuman>,
        others: List<String>,
    ): Plausible? {
        val check = plausibility
        val episode = db.episodeDao().get(episodeId)
        if (check == null || episode == null) return null
        val podcast = db.podcastDao().get(episode.podcastId)
        val ctx = PersonContext(
            podcastTitle = podcast?.title,
            episodeTitle = episode.title,
            notes = notes(episode),
            others = others,
            language = podcast?.language,
        )
        return try {
            check.decide(c.name, c.role, options, ctx)
        } catch (e: PodcastIndexException) {
            Log.i(TAG, "plausibility check failed (${e.kind})")
            null
        }
    }

    /** S5-19: fetches the name's shows on Podcast Index (kept a month): true when this very show is one they host. */
    private suspend fun hostsThisShow(episodeId: Long, row: EpisodePersonEntity): Boolean {
        val shows = enrich.podcasts(dao, row.nameKey, row.name, now()) ?: return false
        val feed = db.episodeDao().get(episodeId)?.let { db.podcastDao().get(it.podcastId) }?.feedUrl
        return feed != null && shows.shows.any { it.hosts && sameFeed(it.feedUrl, feed) }
    }

    /**
     * The wiki facts of [qid], fetched when missing or a month old. A part that can't be had now keeps its old value
     * and is tried again soon: an article without its text is usually a failed request.
     */
    private suspend fun ensureWiki(qid: String) {
        val cached = dao.wiki(qid)
        val whole = cached != null && (cached.lang == null || cached.extract != null)
        val fresh = cached != null && now() - cached.fetchedAtMs < if (whole) PeopleDao.FRESH_MS else RETRY_MS
        if (fresh) return
        try {
            val entity = entity(qid) ?: return
            val (lang, title) = article(entity)
            dao.upsertWiki(facts(entity, lang, title, cached))
        } catch (e: PodcastIndexException) {
            Log.i(TAG, "wiki fetch failed (${e.kind})")
        }
    }

    /** The person page's books, research, albums and the like, when missing or a month old. */
    private suspend fun ensureProfile(qid: String) {
        val fresh = dao.profile(qid)?.let { now() - it.fetchedAtMs < PeopleDao.FRESH_MS } == true
        if (!enrich.wanted || fresh || dao.wiki(qid) == null) return
        try {
            val (lang, title) = article(entity(qid) ?: return)
            enrich.profile(dao, qid, languages(), lang, title, now())
        } catch (e: PodcastIndexException) {
            Log.i(TAG, "profile fetch failed (${e.kind})")
        }
    }

    private suspend fun entity(qid: String): WikiEntity? =
        seen.get(qid) ?: wiki.entities(listOf(qid), languages()).firstOrNull()?.also { seen.put(qid, it) }

    /** The listener's language and title of the person's Wikipedia article, else the English one's. */
    private fun article(entity: WikiEntity): Pair<String?, String?> {
        val lang = languages().firstOrNull { "${it}wiki" in entity.sitelinks }
        return lang to lang?.let { entity.sitelinks.getValue("${it}wiki") }
    }

    private suspend fun facts(entity: WikiEntity, lang: String?, title: String?, old: WikiPersonEntity?) =
        WikiPersonEntity(
            qid = entity.qid,
            label = languages().firstNotNullOfOrNull { entity.labels[it] } ?: entity.labels.values.firstOrNull()
                ?: entity.qid,
            description = languages().firstNotNullOfOrNull { entity.descriptions[it] },
            extract = null,
            imageUrl = null,
            pageUrl = "https://www.wikidata.org/wiki/${entity.qid}",
            lang = lang,
            fetchedAtMs = now(),
        ).withArticle(
            if (lang != null && title != null) summary(lang, title) else null,
            old?.takeIf { it.lang == lang },
        )

    /** Null without an article, and when it can't be read now. */
    private suspend fun summary(lang: String, title: String): WikiSummary? = try {
        wiki.summary(lang, title)
    } catch (e: PodcastIndexException) {
        Log.i(TAG, "article summary failed (${e.kind})")
        null
    }

    /** The episode's own words, against which the namesakes' descriptions are weighed. */
    private suspend fun context(episodeId: Long): String {
        val episode = db.episodeDao().get(episodeId) ?: return ""
        val podcast = db.podcastDao().get(episode.podcastId)
        return listOfNotNull(
            episode.title,
            notes(episode),
            podcast?.title,
            podcast?.description,
        ).joinToString("\n")
    }

    private fun languages() = listOf(language().lowercase(), "en").distinct()

    private companion object {
        const val TAG = "People"
        const val INSTANCE_OF = "P31"
        const val HUMAN = "Q5"

        /** Unfinished episodes taken up again after the open page's. */
        const val CATCH_UP = 10
        const val SEEN = 50

        /** Someone Wikidata didn't know, or several namesakes: asked again after a week. */
        const val UNDECIDED_MS = 7L * 24 * 60 * 60 * 1000

        /** An article whose text didn't come: asked again after an hour. */
        const val RETRY_MS = 60L * 60 * 1000

        /**
         * Lookups before this are asked again: S5-53 (2026-12-14), trouble at Wikidata used to count as "nobody of
         * that name"; S5-74 (2026-12-17 17:00 UTC), an organisation a feed lists was looked for among humans only.
         */
        const val RULES_CHANGED_MS = 1_797_526_800_000L
    }
}

private fun human(e: WikiEntity, langs: List<String>): WikiHuman = WikiHuman(
    qid = e.qid,
    label = langs.firstNotNullOfOrNull { e.labels[it] } ?: e.labels.values.firstOrNull().orEmpty(),
    aliases = langs.flatMap { e.aliases[it].orEmpty() } + e.labels.values,
    description = langs.mapNotNull { e.descriptions[it] }.distinct().joinToString(" · ").ifEmpty { null },
    sitelinks = e.sitelinks.keys.count { it.endsWith("wiki") && it != "commonswiki" },
)

private fun row(now: Long, episodeId: Long, c: PersonCandidate, status: Status, qid: String?, options: String?) =
    EpisodePersonEntity(
        episodeId = episodeId,
        nameKey = c.key,
        name = c.name,
        role = c.role.name,
        source = c.source.name,
        imageUrl = c.imageUrl,
        href = c.href,
        qid = qid,
        status = status.name,
        optionsJson = options,
        resolvedAtMs = now,
    )

/** The full notes; `summary` is often only a subtitle. */
private fun notes(e: EpisodeEntity): String? =
    listOfNotNull(e.contentHtml?.let(::plainText), e.summary?.let(::plainText))
        .maxByOrNull { it.length }

private fun plainText(html: String) = html.replace(TAGS, " ").replace(SPACES, " ").trim()

private val TAGS = Regex("<[^>]+>")
private val SPACES = Regex("\\s+")

/** The article's lead and picture; what didn't come now keeps its [old] value. */
private fun WikiPersonEntity.withArticle(article: WikiSummary?, old: WikiPersonEntity?) = copy(
    description = description ?: article?.description,
    extract = article?.extract ?: old?.extract,
    imageUrl = article?.thumbnailUrl ?: old?.imageUrl,
    pageUrl = article?.pageUrl ?: old?.pageUrl ?: pageUrl,
)
