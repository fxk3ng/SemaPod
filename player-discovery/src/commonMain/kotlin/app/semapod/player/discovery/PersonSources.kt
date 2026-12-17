/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * S5-20: books, research and albums of a person already matched on Wikidata, looked up by the identifier Wikidata
 * gives (Open Library P648, ORCID P496 / OpenAlex P10283, MusicBrainz P434). No name search: only that id goes
 * out, with the generic User-Agent. All three are free and keyless (Felix, 2026-12-10).
 */
class PersonSources(
    private val transport: HttpTransport,
    private val userAgent: String,
    private val openLibrary: String = "https://openlibrary.org",
    private val openAlex: String = "https://api.openalex.org",
    private val musicBrainz: String = "https://musicbrainz.org/ws/2",
) {
    /** The author's works, most editions first as Open Library lists them. */
    suspend fun books(authorId: String, limit: Int = LIMIT): List<Book> {
        if (!OL_AUTHOR.matches(authorId)) return emptyList()
        val body = transport.getJson("$openLibrary/authors/$authorId/works.json?limit=$limit", userAgent, "openlibrary")
        return (body["entries"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val title = o.string("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val cover = (o["covers"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.intOrNull }
                ?.takeIf { it > 0 }
            Book(title, o.string("first_publish_date")?.let(::year), cover?.let { "$COVERS/b/id/$it-M.jpg" })
        }
    }

    /** By ORCID if known, else by OpenAlex author id; null when neither finds the person. */
    suspend fun research(orcid: String?, openAlexId: String?): Research? {
        val key = when {
            orcid != null && ORCID.matches(orcid) -> "orcid:$orcid"
            openAlexId != null && OPENALEX.matches(openAlexId) -> openAlexId
            else -> null
        }
        val author = key?.let { author(it) }
        val id = author?.string("id")?.substringAfterLast('/')?.takeIf { OPENALEX.matches(it) }
        return if (author == null || id == null) null else research(author, id)
    }

    /** Null when OpenAlex doesn't know the id (HTTP 404). */
    private suspend fun author(key: String): JsonObject? = try {
        transport.getJson(
            "$openAlex/authors/$key?select=id,works_count,cited_by_count,last_known_institutions,topics,summary_stats",
            userAgent,
            "openalex",
        )
    } catch (e: PodcastIndexException) {
        if (e.kind == PodcastIndexException.Kind.HTTP) null else throw e
    }

    private suspend fun research(author: JsonObject, id: String): Research {
        val works = transport.getJson(
            "$openAlex/works?filter=author.id:$id&sort=cited_by_count:desc&per-page=$PAPERS" +
                "&select=title,publication_year,cited_by_count",
            userAgent,
            "openalex",
        )
        return Research(
            institutions = (author["last_known_institutions"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.string("display_name") }.take(INSTITUTIONS),
            works = author.int("works_count") ?: 0,
            citations = author.int("cited_by_count") ?: 0,
            hIndex = (author["summary_stats"] as? JsonObject)?.int("h_index"),
            topics = (author["topics"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.string("display_name") }.take(TOPICS),
            topWorks = (works["results"] as? JsonArray).orEmpty().mapNotNull { w ->
                val o = w as? JsonObject ?: return@mapNotNull null
                val title = o.string("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Paper(title, o.int("publication_year"), o.int("cited_by_count") ?: 0)
            },
        )
    }

    /** The artist's albums, oldest first. MusicBrainz asks for one request a second; this is one. */
    suspend fun albums(artistId: String, limit: Int = LIMIT): List<Album> {
        if (!MBID.matches(artistId)) return emptyList()
        val body = transport.getJson(
            "$musicBrainz/release-group?artist=$artistId&type=album&fmt=json&limit=$limit",
            userAgent,
            "musicbrainz",
        )
        return (body["release-groups"] as? JsonArray).orEmpty().mapNotNull { r ->
            val o = r as? JsonObject ?: return@mapNotNull null
            val title = o.string("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Album(title, o.string("first-release-date")?.let(::year))
        }.sortedBy { it.year ?: "9999" }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    companion object {
        private const val LIMIT = 8
        private const val PAPERS = 5
        private const val INSTITUTIONS = 3
        private const val TOPICS = 3
        private const val COVERS = "https://covers.openlibrary.org"
        private val OL_AUTHOR = Regex("""OL\d{1,12}A""")
        private val ORCID = Regex("""\d{4}-\d{4}-\d{4}-\d{3}[\dX]""")
        private val OPENALEX = Regex("""A\d{1,12}""")
        private val MBID = Regex("""[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}""")
        private val YEAR = Regex("""\b(1[5-9]\d\d|20\d\d)\b""")

        /** The year in "1991-09-24", "March 2004" or "2004". */
        internal fun year(date: String): String? = YEAR.find(date)?.value
    }
}
