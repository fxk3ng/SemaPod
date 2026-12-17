/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A Wikidata item with the labels, aliases and descriptions in the asked languages, and its Wikipedia titles. */
data class WikiEntity(
    val qid: String,
    val labels: Map<String, String>,
    val aliases: Map<String, List<String>>,
    val descriptions: Map<String, String>,
    /** "dewiki" → "Jonas Winterfeld". */
    val sitelinks: Map<String, String>,
)

/** An item's labels and the item values of some of its properties (S4-06b): "P371" → presenters' Q-ids. */
data class WikiClaims(val qid: String, val labels: Map<String, String>, val claims: Map<String, List<String>>)

/** Wikipedia's page summary: the lead paragraph and the lead image. */
data class WikiSummary(
    val title: String,
    val description: String?,
    val extract: String?,
    val thumbnailUrl: String?,
    val pageUrl: String?,
)

/**
 * Wikidata and Wikipedia (S4-06a; allowed by CLAUDE.md rule 1). Only a person's name, Wikidata ids and article
 * titles go out, with the app's generic User-Agent; no account, no key. Wikimedia asks clients to stay sequential
 * and cache: [app]'s repository does both.
 */
class Wikimedia(
    private val transport: HttpTransport,
    private val userAgent: String,
    private val wikidataApi: String = WIKIDATA_API,
    private val wikipediaHost: (lang: String) -> String = { "https://$it.wikipedia.org" },
) {
    /** Wikidata ids of humans (P31 = Q5) whose label or alias matches [name], best match first. */
    suspend fun searchHumans(name: String, limit: Int = SEARCH_LIMIT): List<String> = search(name, HUMAN, limit)

    /** Wikidata ids of items that are instances of [instanceOf] and match [text] (S4-06b: a show's own item). */
    suspend fun search(text: String, instanceOf: String, limit: Int = SEARCH_LIMIT): List<String> =
        if (QID.matches(instanceOf)) searchItems("$text haswbstatement:P31=$instanceOf", limit) else emptyList()

    /** Wikidata ids of items of any kind matching [text] (S5-74: an organisation a feed lists as host). */
    suspend fun searchItems(text: String, limit: Int = SEARCH_LIMIT): List<String> {
        val query = encodeQueryValue(text)
        val url = "$wikidataApi?action=query&list=search&srnamespace=0&srlimit=${limit.coerceIn(1, MAX_IDS)}" +
            "&format=json&formatversion=2&srsearch=$query"
        val body = transport.getWikiJson(url, userAgent, "wikidata")
        val hits = (body["query"] as? JsonObject)?.get("search") as? JsonArray
        return hits.orEmpty().mapNotNull { (it as? JsonObject)?.string("title") }.filter { QID.matches(it) }
    }

    /** Labels, aliases and descriptions in [languages]; every Wikipedia title. */
    suspend fun entities(qids: List<String>, languages: List<String>): List<WikiEntity> {
        val ids = qids.filter { QID.matches(it) }.distinct().take(MAX_IDS)
        val langs = languages.filter { LANG.matches(it) }.distinct().ifEmpty { listOf("en") }
        val url = "$wikidataApi?action=wbgetentities&format=json&props=labels%7Caliases%7Cdescriptions%7Csitelinks" +
            "&ids=${ids.joinToString("%7C")}&languages=${langs.joinToString("%7C")}"
        val entities = if (ids.isEmpty()) null else transport.getWikiJson(url, userAgent, "wikidata")["entities"]
        return ids.mapNotNull { id -> ((entities as? JsonObject)?.get(id) as? JsonObject)?.let { entity(id, it) } }
    }

    /** Labels in [languages] and the item values of [properties] (others, and non-item values, are left out). */
    suspend fun claims(qids: List<String>, properties: List<String>, languages: List<String>): List<WikiClaims> {
        val ids = qids.filter { QID.matches(it) }.distinct().take(MAX_IDS)
        val langs = languages.filter { LANG.matches(it) }.distinct().ifEmpty { listOf("en") }
        val props = properties.filter { PID.matches(it) }.toSet()
        val url = "$wikidataApi?action=wbgetentities&format=json&props=labels%7Cclaims" +
            "&ids=${ids.joinToString("%7C")}&languages=${langs.joinToString("%7C")}"
        val entities = if (ids.isEmpty()) {
            null
        } else {
            transport.getWikiJson(
                url,
                userAgent,
                "wikidata",
            )["entities"] as? JsonObject
        }
        return ids.mapNotNull { id ->
            val o = entities?.get(id) as? JsonObject ?: return@mapNotNull null
            if (o.containsKey("missing")) return@mapNotNull null
            val labels = (o["labels"] as? JsonObject).orEmpty().mapNotNull { (lang, v) ->
                (v as? JsonObject)?.string("value")?.let { lang to it }
            }.toMap()
            val claims = (o["claims"] as? JsonObject).orEmpty().filterKeys { it in props }.mapValues { (_, v) ->
                (v as? JsonArray).orEmpty().mapNotNull(::itemValue)
            }
            WikiClaims(id, labels, claims)
        }
    }

    /**
     * Wikidata ids of the [lang] Wikipedia articles that contain every phrase in [phrases] (S4-06b: two hosts named
     * together). Only the phrases go out, quoted, as the search text.
     */
    suspend fun articlesMentioning(lang: String, phrases: List<String>, limit: Int = SEARCH_LIMIT): List<String> {
        val quoted = phrases.map { it.replace("\"", "").trim() }.filter { it.isNotEmpty() }
        if (!LANG.matches(lang) || quoted.size < 2) return emptyList()
        val query = encodeQueryValue(quoted.joinToString(" ") { "\"$it\"" })
        val url = "${wikipediaHost(lang)}/w/api.php?action=query&format=json&formatversion=2&generator=search" +
            "&gsrnamespace=0&gsrlimit=${limit.coerceIn(1, MAX_IDS)}&prop=pageprops&ppprop=wikibase_item" +
            "&gsrsearch=$query"
        val pages = (
            transport.getWikiJson(
                url,
                userAgent,
                "wikipedia",
            )["query"] as? JsonObject
            )?.get("pages") as? JsonArray
        return pages.orEmpty().mapNotNull {
            ((it as? JsonObject)?.get("pageprops") as? JsonObject)?.string("wikibase_item")
        }.filter { QID.matches(it) }
    }

    /** The article's summary, or null when [lang] has no such page (or only a disambiguation page). */
    suspend fun summary(lang: String, title: String): WikiSummary? {
        val path = encodeQueryValue(title.replace(' ', '_'))
        val body = if (LANG.matches(
                lang,
            )
        ) {
            fetchSummary("${wikipediaHost(lang)}/api/rest_v1/page/summary/$path?redirect=true")
        } else {
            null
        }
        return body?.takeIf { it.string("type") != "disambiguation" }?.let { b ->
            val urls = b["content_urls"] as? JsonObject
            WikiSummary(
                title = b.string("title") ?: title,
                description = b.string("description"),
                extract = b.string("extract"),
                thumbnailUrl = (b["thumbnail"] as? JsonObject)?.string("source"),
                pageUrl = (urls?.get("mobile") as? JsonObject)?.string("page")
                    ?: (urls?.get("desktop") as? JsonObject)?.string("page"),
            )
        }
    }

    /** Null for a missing page (HTTP 404); other failures throw. */
    private suspend fun fetchSummary(url: String): JsonObject? = try {
        transport.getWikiJson(url, userAgent, "wikipedia")
    } catch (e: PodcastIndexException) {
        if (e.status == HTTP_NOT_FOUND) null else throw e
    }

    private fun entity(id: String, o: JsonObject): WikiEntity? {
        if (o.containsKey("missing")) return null
        fun values(key: String) = (o[key] as? JsonObject).orEmpty().mapNotNull { (lang, v) ->
            (v as? JsonObject)?.string("value")?.let { lang to it }
        }.toMap()
        val aliases = (o["aliases"] as? JsonObject).orEmpty().mapValues { (_, v) ->
            (v as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.string("value") }
        }
        val sitelinks = (o["sitelinks"] as? JsonObject).orEmpty().mapNotNull { (site, v) ->
            (v as? JsonObject)?.string("title")?.let { site to it }
        }.toMap()
        return WikiEntity(id, values("labels"), aliases, values("descriptions"), sitelinks)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /** A statement's value when it is an item: `mainsnak.datavalue.value.id`. */
    private fun itemValue(statement: kotlinx.serialization.json.JsonElement): String? {
        val snak = (statement as? JsonObject)?.get("mainsnak") as? JsonObject
        val value = (snak?.get("datavalue") as? JsonObject)?.get("value") as? JsonObject
        return value?.string("id")?.takeIf { QID.matches(it) }
    }

    companion object {
        const val WIKIDATA_API = "https://www.wikidata.org/w/api.php"
        private const val SEARCH_LIMIT = 5
        private const val MAX_IDS = 20
        private const val HTTP_NOT_FOUND = 404
        private val QID = Regex("""Q\d{1,12}""")
        private val PID = Regex("""P\d{1,6}""")
        private const val HUMAN = "Q5"
        private val LANG = Regex("""[a-z]{2,3}""")
    }
}
