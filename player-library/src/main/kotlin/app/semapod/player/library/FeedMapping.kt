/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.library

import app.semapod.player.feed.Feed
import app.semapod.player.feed.FeedEpisode
import app.semapod.player.feed.InlineChapter
import app.semapod.player.feed.Person
import app.semapod.player.feed.Soundbite
import app.semapod.player.feed.fetch.FeedValidators
import app.semapod.player.feed.opml.OpmlParser
import app.semapod.sema.core.people.FeedPerson
import app.semapod.sema.core.people.PeopleJson
import app.semapod.sema.core.publisher.Highlight
import app.semapod.sema.core.publisher.PublisherExtras
import app.semapod.sema.core.publisher.RecommendedPodcast
import app.semapod.sema.core.publisher.SupportLink
import app.semapod.sema.core.publisher.SupportLinks
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.EpisodeTranscriptEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Feed metadata onto a podcast row; a successful fetch also clears the error state. */
internal fun PodcastEntity.withFeed(feed: Feed, v: FeedValidators, now: Long) = copy(
    title = feed.title ?: title,
    author = feed.author ?: feed.ownerName,
    description = feed.description,
    imageUrl = feed.imageUrl,
    link = feed.link ?: link,
    language = feed.language,
    podcastGuid = feed.podcastGuid,
    explicit = feed.explicit,
    personsJson = feed.persons.toJson(),
    supportJson = SupportLinks.encode(feed.supportLinks()),
    recommendedJson = PublisherExtras.encodeRecommended(feed.recommended()),
    license = feed.license?.name,
    licenseUrl = feed.license?.url,
    categories = feed.categories.joinToString("\n").ifEmpty { null },
    etag = v.etag,
    lastModified = v.lastModified,
    bodyHash = v.bodyHash,
    lastAttemptMs = now,
    lastSuccessMs = now,
    lastError = null,
    consecutiveFailures = 0,
)

/** S5-56: where listeners can support this podcast. */
fun Feed.supportLinks(): List<SupportLink> = SupportLinks.of(
    tags = funding.map { SupportLink(it.url, it.title) },
    channel = listOf(description, link),
    notes = episodes.sortedByDescending { it.pubDateEpochMs ?: Long.MIN_VALUE }.map { it.contentHtml ?: it.summary },
)

/** S5-57: only those with an address: finding a feed by its guid would ask a directory. */
private fun Feed.recommended(): List<RecommendedPodcast> = podroll.mapNotNull { p ->
    p.feedUrl?.let(OpmlParser::normaliseFeedUrl)?.let { RecommendedPodcast(it, p.title?.ifBlank { null }) }
}.distinctBy { it.feedUrl }

private fun List<Soundbite>.highlights() = PublisherExtras.encodeHighlights(
    map { Highlight((it.startSeconds * MS_PER_S).toLong(), (it.durationSeconds * MS_PER_S).toLong(), it.title) },
)

internal fun FeedEpisode.toIncoming() = IncomingEpisode(
    EpisodeEntity(
        podcastId = 0,
        stableId = stableId,
        guid = guid,
        title = title,
        summary = summary,
        contentHtml = contentHtml,
        link = link,
        pubDateMs = pubDateEpochMs,
        enclosureUrl = enclosure?.url,
        enclosureType = enclosure?.mimeType,
        enclosureBytes = enclosure?.lengthBytes,
        durationS = durationSeconds,
        season = season,
        episodeNumber = episode,
        episodeType = episodeType,
        explicit = explicit,
        imageUrl = imageUrl,
        chaptersUrl = chapters?.url,
        chaptersType = chapters?.type,
        inlineChaptersJson = inlineChapters.takeIf { it.isNotEmpty() }?.let(::toChaptersJson),
        personsJson = persons.toJson(),
        highlightsJson = soundbites.highlights(),
        commentsUrl = commentsUrl,
        firstSeenMs = 0,
    ),
    transcripts.map {
        EpisodeTranscriptEntity(episodeId = 0, url = it.url, type = it.type, language = it.language, rel = it.rel)
    },
)

/** S4-06a: hosts and guests as the people lookup reads them. */
private fun List<Person>.toJson() = PeopleJson.encodePersons(map { FeedPerson(it.name, it.role, it.imageUrl, it.href) })

/** Podlove chapters in P2.0 JSON shape, so one parser ([app.semapod.sema.core.publisher.ChaptersJson]) reads both. */
internal fun toChaptersJson(chapters: List<InlineChapter>): String = buildJsonObject {
    put("version", "1.2.0")
    putJsonArray("chapters") {
        chapters.forEach { c ->
            addJsonObject {
                put("startTime", c.startMs / MS_PER_S)
                put("title", c.title)
                c.href?.let { put("url", it) }
                c.imageUrl?.let { put("img", it) }
            }
        }
    }
}.toString()

private const val MS_PER_S = 1000.0
