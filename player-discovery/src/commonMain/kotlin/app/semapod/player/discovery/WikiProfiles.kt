/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** S5-20: a person's Wikidata facts (labels resolved) and the ids that lead to other sources. */
data class WikiProfile(
    val facts: PersonFacts,
    val openLibraryId: String? = null,
    val orcid: String? = null,
    val openAlexId: String? = null,
    val musicBrainzId: String? = null,
)

/** S5-20: what Wikidata and Wikipedia say about a person already matched, for the person page. */
class WikiProfiles(
    private val transport: HttpTransport,
    private val userAgent: String,
    private val wikidataApi: String = Wikimedia.WIKIDATA_API,
    private val wikipediaHost: (lang: String) -> String = { "https://$it.wikipedia.org" },
) {
    /**
     * S5-20: born, died, birthplace, occupations, employers, education, awards and website, as labels in
     * [languages]; and the person's ids at Open Library, ORCID, OpenAlex and MusicBrainz. Two requests: the
     * statements, then the labels of the items they name.
     */
    suspend fun profile(qid: String, languages: List<String>): WikiProfile? {
        val claims = if (QID.matches(qid)) claimsOf(qid) else null
        return claims?.let {
            profileFrom(it, languages.filter { l -> LANG.matches(l) }.distinct().ifEmpty { listOf("en") })
        }
    }

    private suspend fun claimsOf(qid: String): JsonObject? {
        val url = "$wikidataApi?action=wbgetentities&format=json&props=claims&ids=$qid"
        val o = (transport.getWikiJson(url, userAgent, "wikidata")["entities"] as? JsonObject)?.get(qid) as? JsonObject
        return o?.get("claims") as? JsonObject
    }

    private suspend fun profileFrom(claims: JsonObject, langs: List<String>): WikiProfile {
        fun values(p: String): List<JsonElement> = (claims[p] as? JsonArray).orEmpty()
            .filter { s -> (s as? JsonObject)?.string("rank") != "deprecated" }
            .mapNotNull { s -> ((s as? JsonObject)?.get("mainsnak") as? JsonObject)?.get("datavalue") as? JsonObject }
            .mapNotNull { it["value"] }
        fun items(p: String, max: Int) = values(p).mapNotNull { (it as? JsonObject)?.string("id") }
            .filter { QID.matches(it) }.distinct().take(max)
        fun text(p: String) = values(p).firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull }
        fun date(p: String) = values(p).firstNotNullOfOrNull { (it as? JsonObject)?.let(::wikiDate) }
        val ids = mapOf(
            "P19" to items("P19", 1),
            "P106" to items("P106", FACTS),
            "P108" to items("P108", FACTS),
            "P69" to items("P69", FACTS),
            "P166" to items("P166", FACTS),
        )
        val labels = labels(ids.values.flatten(), langs)
        fun named(p: String) = ids.getValue(p).mapNotNull { labels[it] }
        return WikiProfile(
            facts = PersonFacts(
                born = date("P569"),
                birthPlace = named("P19").firstOrNull(),
                died = date("P570"),
                occupations = named("P106"),
                employers = named("P108"),
                education = named("P69"),
                awards = named("P166"),
                website = text("P856")?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
            ),
            openLibraryId = text("P648"),
            orcid = text("P496"),
            openAlexId = text("P10283"),
            musicBrainzId = text("P434"),
        )
    }

    /** The whole intro of the [lang] article as plain text (TextExtracts), or null without one. */
    suspend fun intro(lang: String, title: String): String? {
        if (!LANG.matches(lang)) return null
        val url = "${wikipediaHost(lang)}/w/api.php?action=query&format=json&formatversion=2&prop=extracts" +
            "&exintro=1&explaintext=1&redirects=1&titles=${encodeQueryValue(title)}"
        val pages = (
            transport.getWikiJson(
                url,
                userAgent,
                "wikipedia",
            )["query"] as? JsonObject
            )?.get("pages") as? JsonArray
        return (pages?.firstOrNull() as? JsonObject)?.string("extract")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private suspend fun labels(qids: List<String>, langs: List<String>): Map<String, String> =
        qids.distinct().chunked(MAX_IDS).flatMap { chunk ->
            val url = "$wikidataApi?action=wbgetentities&format=json&props=labels" +
                "&ids=${chunk.joinToString("%7C")}&languages=${langs.joinToString("%7C")}"
            val entities = transport.getWikiJson(url, userAgent, "wikidata")["entities"] as? JsonObject
            chunk.mapNotNull { id ->
                val l = ((entities?.get(id) as? JsonObject)?.get("labels") as? JsonObject).orEmpty()
                langs.firstNotNullOfOrNull { (l[it] as? JsonObject)?.string("value") }?.let { id to it }
            }
        }.toMap()

    /** "+1972-06-12T00:00:00Z" at day precision (11) → "1972-06-12"; at year precision (9) → "1972". */
    private fun wikiDate(v: JsonObject): String? {
        val day = v.string("time")?.let { DATE.find(it)?.value }
        val precision = (v["precision"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        return when {
            day == null -> null
            precision >= DAY_PRECISION -> day
            precision >= YEAR_PRECISION -> day.take(YEAR_CHARS)
            else -> null
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        val QID = Regex("""Q\d{1,12}""")
        val LANG = Regex("""[a-z]{2,3}""")
        val DATE = Regex("""\d{4}-\d{2}-\d{2}""")
        const val MAX_IDS = 20
        const val FACTS = 4
        const val DAY_PRECISION = 11
        const val YEAR_PRECISION = 9
        const val YEAR_CHARS = 4
    }
}
