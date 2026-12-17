/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.sem.KeyQuote
import app.semapod.sema.core.sem.SemanticEpisodeModel

/** A chapter someone has a say in: [startMs] is where they first speak in it. */
data class SpokenTopic(val title: String, val startMs: Long, val talkMs: Long)

/** What one person says in an episode (S4-07). [totalMs] is everybody's talk time. */
data class SpokenPart(
    val talkMs: Long,
    val totalMs: Long,
    val topics: List<SpokenTopic> = emptyList(),
    val quotes: List<KeyQuote> = emptyList(),
)

/**
 * Talk time, topics and quotes of a person, from the analysis: the speakers whose name is theirs. Nothing is made
 * up: topics are the episode's chapters, quotes the ones the summary stage took word for word.
 */
object InTheirWords {
    private const val MAX_TOPICS = 4
    private const val MAX_QUOTES = 3

    /** Less than this in a chapter is an interjection, not a topic of theirs. */
    private const val MIN_TOPIC_MS = 20_000L

    /** [chapters] as the player shows them, so also the publisher's. Null when nobody here has the name [nameKey]. */
    fun of(nameKey: String, sem: SemanticEpisodeModel, chapters: List<Chapter>): SpokenPart? {
        val theirs = sem.speakers.filter { s -> s.label?.let(PersonNames::key) == nameKey }.map { it.id }.toSet()
        if (theirs.isEmpty()) return null
        val said = sem.utterances.filter { it.speakerId in theirs }
        val measured = sem.speakers.filter { it.id in theirs }.sumOf { it.talkTimeMs }
        return SpokenPart(
            // A transcript with speakers but no diarization has no measured time: then the lines' lengths.
            talkMs = measured.takeIf { it > 0 } ?: said.sumOf { it.endMs - it.startMs },
            totalMs = sem.speakers.sumOf { it.talkTimeMs }.takeIf { measured > 0 }
                ?: sem.utterances.sumOf { it.endMs - it.startMs },
            topics = topics(said.map { it.startMs to it.endMs }, chapters),
            quotes = sem.summary?.quotes.orEmpty().filter { it.speakerId in theirs }.take(MAX_QUOTES),
        ).takeIf { it.talkMs > 0 }
    }

    private fun topics(said: List<Pair<Long, Long>>, chapters: List<Chapter>): List<SpokenTopic> =
        chapters.mapIndexedNotNull { i, c ->
            val title = c.title?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            val end = chapters.getOrNull(i + 1)?.startMs ?: Long.MAX_VALUE
            val here = said.filter { (from, to) -> (from + to) / 2 in c.startMs until end }
            val talk = here.sumOf { (from, to) -> to - from }
            here.firstOrNull()?.takeIf { talk >= MIN_TOPIC_MS }?.let { SpokenTopic(title, it.first, talk) }
        }.sortedByDescending { it.talkMs }.take(MAX_TOPICS).sortedBy { it.startMs }
}

/** A Wikidata id a listener pastes to say who someone is: "Q42" or the item's address; null for anything else. */
fun wikidataId(text: String): String? =
    Regex("""(?:https?://(?:www\.|m\.)?wikidata\.org/(?:wiki|entity)/)?(Q[1-9]\d{0,11})/?""", RegexOption.IGNORE_CASE)
        .matchEntire(text.trim())?.groupValues?.get(1)?.uppercase()
