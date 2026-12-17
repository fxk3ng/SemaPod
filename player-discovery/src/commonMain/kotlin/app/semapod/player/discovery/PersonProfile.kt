/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * S5-20: what the sources say about one person, shown on the person page instead of a link out. Wikipedia's whole
 * intro and Wikidata's facts; books (Open Library), research (OpenAlex) and albums (MusicBrainz) when Wikidata
 * links the person there. Kept as JSON per Wikidata id.
 */
@Serializable
data class PersonProfile(
    val intro: String? = null,
    /** The Wikipedia the intro is from, and its article title, for the CC BY-SA attribution. */
    val introLang: String? = null,
    val introTitle: String? = null,
    val facts: PersonFacts = PersonFacts(),
    val books: List<Book> = emptyList(),
    val research: Research? = null,
    val albums: List<Album> = emptyList(),
) {
    fun encode(): String = profileJson.encodeToString(serializer(), this)

    companion object {
        fun decode(json: String?): PersonProfile? =
            json?.let { decodeOrNull(it) { s -> profileJson.decodeFromString(serializer(), s) } }
    }
}

/** Wikidata statements, as labels in the listener's language; dates as ISO `yyyy-mm-dd` (or `yyyy`). */
@Serializable
data class PersonFacts(
    val born: String? = null,
    val birthPlace: String? = null,
    val died: String? = null,
    val occupations: List<String> = emptyList(),
    val employers: List<String> = emptyList(),
    val education: List<String> = emptyList(),
    val awards: List<String> = emptyList(),
    val website: String? = null,
) {
    val isEmpty: Boolean
        get() = born == null && died == null && occupations.isEmpty() && employers.isEmpty() &&
            education.isEmpty() && awards.isEmpty() && website == null
}

@Serializable
data class Book(val title: String, val year: String? = null, val coverUrl: String? = null)

@Serializable
data class Research(
    val institutions: List<String> = emptyList(),
    val works: Int = 0,
    val citations: Int = 0,
    val hIndex: Int? = null,
    val topics: List<String> = emptyList(),
    val topWorks: List<Paper> = emptyList(),
)

@Serializable
data class Paper(val title: String, val year: Int? = null, val citations: Int = 0)

@Serializable
data class Album(val title: String, val year: String? = null)

/** S5-19: the person's podcasts according to Podcast Index, one entry per show. */
@Serializable
data class ShowAppearance(
    val feedTitle: String,
    val feedUrl: String?,
    val imageUrl: String?,
    /** Episodes found with the person (Podcast Index returns at most a page; a lower bound). */
    val episodes: Int,
    /** The person is the show's author or owner, or in so many of its episodes that they host it. */
    val hosts: Boolean,
    val latestTitle: String? = null,
)

@Serializable
data class ShowAppearances(val shows: List<ShowAppearance> = emptyList()) {
    fun encode(): String = profileJson.encodeToString(serializer(), this)

    companion object {
        fun decode(json: String?): ShowAppearances? =
            json?.let { decodeOrNull(it) { s -> profileJson.decodeFromString(serializer(), s) } }
    }
}

/** A cache entry from an older shape reads as missing and is fetched again. */
@Suppress("SwallowedException")
private fun <T> decodeOrNull(json: String, decode: (String) -> T): T? = try {
    decode(json)
} catch (e: SerializationException) {
    null
} catch (e: IllegalArgumentException) {
    null
}

private val profileJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}
