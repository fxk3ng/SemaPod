/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** GET a JSON object, with every failure mapped to a [PodcastIndexException] kind (no API key involved). */
internal suspend fun HttpTransport.getJson(url: String, userAgent: String, label: String): JsonObject {
    val response = fetch(url, userAgent, label)
    val kind = when (response.status) {
        in HTTP_OK -> null

        HTTP_TOO_MANY_REQUESTS, HTTP_FORBIDDEN -> PodcastIndexException.Kind.RATE_LIMITED

        // Apple answers 403
        else -> PodcastIndexException.Kind.HTTP
    }
    if (kind != null) {
        val why = "$label: HTTP ${response.status}"
        throw PodcastIndexException(kind, why, status = response.status, retryAfterS = response.retryAfterS)
    }
    return parseObject(response.body, label)
}

/**
 * [getJson] from Wikidata or Wikipedia (S5-53). Their API reports trouble ("maxlag", "ratelimited") with HTTP 200 and
 * an "error" object, which would read like an empty answer: "nobody of that name". Trouble that passes is tried once
 * more after a moment.
 *
 * S5-58: they allow about ten requests a minute (measured 2026-12-14), then answer 429 and how long to wait, some
 * 40 s. That long is waited, or an episode with three people would never get through.
 */
internal suspend fun HttpTransport.getWikiJson(url: String, userAgent: String, label: String): JsonObject {
    suspend fun once() = getJson(url, userAgent, label).also {
        if ("error" in it) throw PodcastIndexException(PodcastIndexException.Kind.RATE_LIMITED, "$label: API error")
    }
    return try {
        once()
    } catch (e: PodcastIndexException) {
        val passes = e.kind == PodcastIndexException.Kind.RATE_LIMITED || (e.status ?: 0) >= HTTP_SERVER_ERROR
        val wait = e.retryAfterS?.let { (it.coerceAtLeast(0) + 1) * MS_PER_S } ?: RETRY_AFTER_MS
        if (!passes || wait > LONGEST_WAIT_MS) throw e
        delay(wait)
        once()
    }
}

private suspend fun HttpTransport.fetch(url: String, userAgent: String, label: String): HttpResponse = try {
    get(url, mapOf("User-Agent" to userAgent, "Accept" to "application/json"))
} catch (e: CancellationException) {
    throw e
} catch (@Suppress("TooGenericExceptionCaught") e: Exception) { // transports throw platform IO types
    throw PodcastIndexException(PodcastIndexException.Kind.NETWORK, "$label: ${e.message}", e)
}

private fun parseObject(body: String, label: String): JsonObject = try {
    directoryJson.parseToJsonElement(body).jsonObject
} catch (e: SerializationException) {
    throw PodcastIndexException(PodcastIndexException.Kind.PARSE, "$label: ${e.message}", e)
} catch (e: IllegalArgumentException) { // jsonObject on a non-object
    throw PodcastIndexException(PodcastIndexException.Kind.PARSE, "$label: ${e.message}", e)
}

internal val directoryJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
}

private val HTTP_OK = 200..299
private const val HTTP_SERVER_ERROR = 500
private const val RETRY_AFTER_MS = 1_500L
private const val LONGEST_WAIT_MS = 90_000L
private const val MS_PER_S = 1_000L
private const val HTTP_FORBIDDEN = 403
private const val HTTP_TOO_MANY_REQUESTS = 429
