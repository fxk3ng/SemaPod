/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.library

import androidx.room.withTransaction
import app.semapod.player.feed.fetch.FeedFetcher
import app.semapod.player.feed.fetch.FeedValidators
import app.semapod.player.feed.fetch.FetchResult
import app.semapod.player.feed.opml.OpmlFeed
import app.semapod.player.feed.opml.OpmlParseException
import app.semapod.player.feed.opml.OpmlParser
import app.semapod.player.feed.opml.OpmlWriter
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.library.PodcastWithCount
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

fun interface WallClock {
    fun nowMs(): Long
}

sealed interface SubscribeResult {
    data class Subscribed(val podcastId: Long, val title: String?, val episodes: Int) : SubscribeResult

    data class AlreadySubscribed(val podcastId: Long) : SubscribeResult

    data object InvalidUrl : SubscribeResult

    data class Failed(val kind: FetchResult.Failed.Kind, val message: String) : SubscribeResult
}

data class RefreshOutcome(
    val podcastId: Long,
    val status: Status,
    val newEpisodes: Int = 0,
    val error: String? = null,
) {
    enum class Status { UPDATED, NOT_MODIFIED, FAILED, GONE, SKIPPED }
}

data class RefreshSummary(val outcomes: List<RefreshOutcome>) {
    val newEpisodes: Int get() = outcomes.sumOf { it.newEpisodes }
    val failed: Int get() = outcomes.count { it.status == RefreshOutcome.Status.FAILED }
}

/**
 * Other modules react to library changes without player-library knowing them (e.g. S1-05 auto-download after a
 * refresh, deleting downloads after unsubscribe). Contributed with Hilt `@IntoSet`.
 */
interface LibraryHook {
    suspend fun afterRefresh(summary: RefreshSummary) {}

    suspend fun afterUnsubscribe(podcastId: Long) {}
}

data class OpmlImportSummary(val addedIds: List<Long>, val alreadySubscribed: Int, val warnings: List<String>)

/**
 * Subscriptions and feed refresh (PLAN S1-04, ADR-006). No accounts: the subscription list *is* this database, and
 * OPML import/export is how it moves between apps and phones.
 */
@Singleton
class LibraryRepository @Inject constructor(
    private val db: SemaPodDatabase,
    private val fetcher: FeedFetcher,
    private val clock: WallClock,
    private val hooks: Set<@JvmSuppressWildcards LibraryHook>,
) {
    private val podcasts = db.podcastDao()
    private val episodes = db.episodeDao()
    private val locks = HashMap<Long, Mutex>()

    fun subscriptions(): Flow<List<PodcastWithCount>> = podcasts.observeSubscriptions()

    fun episodes(podcastId: Long): Flow<List<EpisodeEntity>> = episodes.observeForPodcast(podcastId)

    suspend fun podcast(podcastId: Long): PodcastEntity? = podcasts.get(podcastId)

    /** Fetches before inserting, so a mistyped URL is reported at once instead of leaving a dead subscription. */
    @Suppress("ReturnCount") // invalid URL, already subscribed (before and after redirects), fetch outcome
    suspend fun subscribe(rawUrl: String): SubscribeResult {
        val url = OpmlParser.normaliseFeedUrl(rawUrl) ?: return SubscribeResult.InvalidUrl
        podcasts.byFeedUrl(url)?.let { return SubscribeResult.AlreadySubscribed(it.id) }
        return when (val r = fetcher.fetch(url)) {
            is FetchResult.Updated -> {
                val finalUrl = r.permanentUrl ?: url
                podcasts.byFeedUrl(finalUrl)?.let { return SubscribeResult.AlreadySubscribed(it.id) }
                val now = clock.nowMs()
                val id = db.withTransaction {
                    val id = podcasts.insert(
                        PodcastEntity(feedUrl = finalUrl, title = null, subscribedAtMs = now)
                            .withFeed(r.parsed.feed, r.validators, now),
                    )
                    episodes.sync(id, r.parsed.feed.episodes.map { it.toIncoming() }, now)
                    id
                }
                SubscribeResult.Subscribed(id, r.parsed.feed.title, r.parsed.feed.episodes.size)
            }

            is FetchResult.NotModified -> SubscribeResult.Failed(
                FetchResult.Failed.Kind.SERVER,
                "304 without a cached copy",
            )

            is FetchResult.Failed -> SubscribeResult.Failed(r.kind, r.message)
        }
    }

    suspend fun unsubscribe(podcastId: Long) {
        podcasts.delete(podcastId)
        hooks.forEach { it.afterUnsubscribe(podcastId) }
    }

    suspend fun refreshAll(): RefreshSummary = refresh(podcasts.refreshableIds())

    /** Refreshes [ids] with at most [MAX_PARALLEL] requests in flight; per-feed failures don't stop the rest. */
    suspend fun refresh(ids: List<Long>): RefreshSummary = coroutineScope {
        val permits = Semaphore(MAX_PARALLEL)
        RefreshSummary(ids.distinct().map { id -> async { permits.withPermit { refresh(id) } } }.awaitAll())
    }.also { summary -> hooks.forEach { it.afterRefresh(summary) } }

    suspend fun refresh(podcastId: Long): RefreshOutcome = lockFor(podcastId).withLock {
        val p = podcasts.get(podcastId) ?: return@withLock RefreshOutcome(podcastId, RefreshOutcome.Status.SKIPPED)
        if (p.gone) return@withLock RefreshOutcome(podcastId, RefreshOutcome.Status.GONE)
        val now = clock.nowMs()
        val r = fetcher.fetch(p.feedUrl, FeedValidators(p.etag, p.lastModified, p.bodyHash))
        val url = r.permanentUrl?.takeIf { podcasts.byFeedUrl(it) == null } ?: p.feedUrl
        when (r) {
            is FetchResult.Updated -> db.withTransaction {
                // itunes:new-feed-url: switch URL and drop validators, the next refresh fetches the new feed.
                val moved = r.movedTo?.takeIf { podcasts.byFeedUrl(it) == null }
                val updated = p.withFeed(r.parsed.feed, r.validators, now).let {
                    if (moved !=
                        null
                    ) {
                        it.copy(feedUrl = moved, etag = null, lastModified = null, bodyHash = null)
                    } else {
                        it.copy(feedUrl = url)
                    }
                }
                podcasts.update(updated)
                val counts = episodes.sync(podcastId, r.parsed.feed.episodes.map { it.toIncoming() }, now)
                RefreshOutcome(podcastId, RefreshOutcome.Status.UPDATED, counts.added)
            }

            is FetchResult.NotModified -> {
                podcasts.update(
                    p.copy(
                        feedUrl = url,
                        etag = r.validators.etag,
                        lastModified = r.validators.lastModified,
                        bodyHash = r.validators.bodyHash,
                        lastAttemptMs = now,
                        lastSuccessMs = now,
                        lastError = null,
                        consecutiveFailures = 0,
                    ),
                )
                RefreshOutcome(podcastId, RefreshOutcome.Status.NOT_MODIFIED)
            }

            is FetchResult.Failed -> {
                val gone = r.kind == FetchResult.Failed.Kind.GONE
                podcasts.update(
                    p.copy(
                        feedUrl = url,
                        lastAttemptMs = now,
                        lastError = r.message,
                        consecutiveFailures =
                        p.consecutiveFailures + 1,
                        gone = gone,
                    ),
                )
                RefreshOutcome(
                    podcastId,
                    if (gone) RefreshOutcome.Status.GONE else RefreshOutcome.Status.FAILED,
                    error = r.message,
                )
            }
        }
    }

    /**
     * Adds every feed in the file that isn't subscribed yet, as a placeholder with the OPML title. Nothing is
     * fetched here; the caller schedules a refresh of [OpmlImportSummary.addedIds] (so a 300-feed import returns
     * at once and the downloads run under WorkManager's network constraint).
     */
    suspend fun importOpml(bytes: ByteArray): OpmlImportSummary {
        val doc = try {
            OpmlParser.parse(bytes)
        } catch (e: OpmlParseException) {
            return OpmlImportSummary(emptyList(), 0, listOf(e.message.orEmpty()))
        }
        val now = clock.nowMs()
        var existing = 0
        val added = db.withTransaction {
            doc.feeds.mapNotNull { f ->
                val id = podcasts.insert(
                    PodcastEntity(
                        feedUrl = f.xmlUrl,
                        title = f.title,
                        link = f.htmlUrl,
                        opmlGroup = f.groups.takeIf { it.isNotEmpty() }?.joinToString(GROUP_SEPARATOR),
                        subscribedAtMs = now,
                    ),
                )
                if (id == -1L) existing++
                id.takeIf { it != -1L }
            }
        }
        return OpmlImportSummary(added, existing, doc.warnings)
    }

    suspend fun exportOpml(): String = OpmlWriter.write(
        title = "SemaPod subscriptions",
        feeds = podcasts.all().map {
            OpmlFeed(it.feedUrl, it.title, it.link, it.opmlGroup?.split(GROUP_SEPARATOR).orEmpty())
        },
        createdEpochMs = clock.nowMs(),
    )

    private fun lockFor(id: Long): Mutex = synchronized(locks) { locks.getOrPut(id) { Mutex() } }

    companion object {
        const val MAX_PARALLEL = 4
        private const val GROUP_SEPARATOR = " / "
    }
}
