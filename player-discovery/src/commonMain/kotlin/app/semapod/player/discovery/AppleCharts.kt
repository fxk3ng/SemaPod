/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive

/**
 * Apple's top podcasts per country (no key). The chart lists Apple ids only; one lookup call turns them into
 * feeds. Only the country goes out (rule 1). Shows without a public feed are left out.
 */
class AppleCharts(
    private val transport: HttpTransport,
    private val userAgent: String,
    private val chartsUrl: String = CHARTS_URL,
    private val lookupUrl: String = AppleDirectory.BASE_URL,
) {
    suspend fun top(country: String?, max: Int = DEFAULT_MAX): List<IndexPodcast> {
        val store = country?.lowercase()?.takeIf { it.length == 2 && it.all(Char::isLetter) } ?: FALLBACK_COUNTRY
        val count = max.coerceIn(1, MAX)
        val chart = transport.getJson("$chartsUrl$store/podcasts/top/$count/podcasts.json", userAgent, "charts")
        val ids = ((chart["feed"] as? JsonObject)?.get("results") as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull?.toLongOrNull() }
        if (ids.isEmpty()) return emptyList()
        val lookup = transport.getJson(
            "${lookupUrl}lookup?id=${ids.joinToString(",")}&entity=podcast&country=$store",
            userAgent,
            "lookup",
        )
        val byId = (lookup["results"] as? JsonArray).orEmpty().mapNotNull { e ->
            try {
                directoryJson.decodeFromJsonElement<AppleResult>(e).toModel()
            } catch (_: SerializationException) {
                null
            }
        }.associateBy { it.id }
        return ids.mapNotNull { byId[it] } // chart order
    }

    companion object {
        const val CHARTS_URL = "https://rss.marketingtools.apple.com/api/v2/"
        const val DEFAULT_MAX = 50
        private const val MAX = 100
        private const val FALLBACK_COUNTRY = "us"
    }
}
