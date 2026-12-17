/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

/** Podcast Index REST API 1.0, signed per https://podcastindex-org.github.io/docs-api/ ("Authentication"). */
internal class PodcastIndexClient(
    private val credentials: PodcastIndexCredentials,
    private val transport: HttpTransport,
    private val userAgent: String,
    private val nowEpochS: () -> Long,
    private val baseUrl: String = BASE_URL,
) : PodcastIndex {
    override suspend fun search(term: String, max: Int): List<IndexPodcast> =
        feeds(call("search/byterm", "q" to term, "max" to clamp(max).toString()))

    override suspend fun trending(
        max: Int,
        language: String?,
        categories: List<String>,
        sinceEpochS: Long?,
    ): List<IndexPodcast> = feeds(
        call(
            "podcasts/trending",
            "max" to clamp(max).toString(),
            "lang" to language,
            "cat" to categories.takeIf { it.isNotEmpty() }?.joinToString(","),
            "since" to sinceEpochS?.toString(),
        ),
    )

    override suspend fun episodesByPerson(name: String, max: Int): List<IndexEpisode> {
        val items = call("search/byperson", "q" to name, "max" to clamp(max).toString())["items"] as? JsonArray
        return items.orEmpty().mapNotNull { decode<EpisodeDto>(it).toModel() }
    }

    override suspend fun podcastByGuid(guid: String): IndexPodcast? {
        // Not found comes back as status "true" with "feed": [] rather than a 404.
        val feed = call("podcasts/byguid", "guid" to guid)["feed"] as? JsonObject ?: return null
        return decode<FeedDto>(feed).toModel()
    }

    internal fun signedHeaders(): Map<String, String> {
        val date = nowEpochS().toString()
        return mapOf(
            "User-Agent" to userAgent,
            "X-Auth-Key" to credentials.apiKey,
            "X-Auth-Date" to date,
            "Authorization" to Sha1.hex((credentials.apiKey + credentials.apiSecret + date).encodeToByteArray()),
        )
    }

    internal fun url(path: String, params: List<Pair<String, String?>>): String {
        val query = params.mapNotNull { (k, v) -> v?.let { "$k=${encodeQueryValue(it)}" } }.joinToString("&")
        return if (query.isEmpty()) "$baseUrl$path" else "$baseUrl$path?$query"
    }

    private suspend fun call(path: String, vararg params: Pair<String, String?>): JsonObject {
        val response = fetch(path, params.toList())
        httpErrorKind(response.status)?.let { throw PodcastIndexException(it, "$path: HTTP ${response.status}") }
        val body = parse(path, response.body)
        // "status" is the string "true"/"false" in practice; accept a JSON boolean too.
        val ok = (body["status"] as? JsonPrimitive)?.content?.equals("true", ignoreCase = true) ?: true
        if (!ok) {
            val description = (body["description"] as? JsonPrimitive)?.content.orEmpty()
            throw PodcastIndexException(PodcastIndexException.Kind.API, "$path: $description")
        }
        return body
    }

    private suspend fun fetch(path: String, params: List<Pair<String, String?>>): HttpResponse = try {
        transport.get(url(path, params), signedHeaders())
    } catch (e: PodcastIndexException) {
        throw e
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) { // transports throw platform IO types
        throw PodcastIndexException(PodcastIndexException.Kind.NETWORK, "$path: ${e.message}", e)
    }

    private fun parse(path: String, body: String): JsonObject = try {
        json.parseToJsonElement(body).jsonObject
    } catch (e: SerializationException) {
        throw PodcastIndexException(PodcastIndexException.Kind.PARSE, "$path: ${e.message}", e)
    } catch (e: IllegalArgumentException) { // jsonObject on a non-object
        throw PodcastIndexException(PodcastIndexException.Kind.PARSE, "$path: ${e.message}", e)
    }

    private fun feeds(body: JsonObject): List<IndexPodcast> =
        (body["feeds"] as? JsonArray).orEmpty().mapNotNull { decode<FeedDto>(it).toModel() }

    private inline fun <reified T> decode(e: JsonElement): T = try {
        json.decodeFromJsonElement<T>(e)
    } catch (ex: SerializationException) {
        throw PodcastIndexException(PodcastIndexException.Kind.PARSE, ex.message ?: "decode failed", ex)
    }

    companion object {
        const val BASE_URL = "https://api.podcastindex.org/api/1.0/"

        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
            explicitNulls = false
        }
    }
}

private fun clamp(max: Int) = max.coerceIn(1, PodcastIndex.MAX_RESULTS)

private fun httpErrorKind(status: Int): PodcastIndexException.Kind? = when (status) {
    in HTTP_OK -> null
    HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> PodcastIndexException.Kind.AUTH
    HTTP_TOO_MANY_REQUESTS -> PodcastIndexException.Kind.RATE_LIMITED
    else -> PodcastIndexException.Kind.HTTP
}

private val HTTP_OK = 200..299
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_TOO_MANY_REQUESTS = 429
