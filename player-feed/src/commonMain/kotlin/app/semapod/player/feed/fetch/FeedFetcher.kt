/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed.fetch

import app.semapod.player.feed.Feed
import app.semapod.player.feed.FeedParseException
import app.semapod.player.feed.FeedParseResult
import app.semapod.player.feed.FeedParser
import kotlin.coroutines.cancellation.CancellationException

/**
 * One HTTP GET, **without following redirects** (the fetcher follows them itself so it can tell permanent moves
 * from temporary ones). Header names in [FeedHttpResponse.headers] are lower-case.
 */
fun interface FeedHttp {
    suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): FeedHttpResponse
}

/** [body] holds at most `maxBytes + 1` bytes, so the caller can detect an oversized response. */
class FeedHttpResponse(val status: Int, val headers: Map<String, String>, val body: ByteArray)

/** What the database remembers about a feed between refreshes. */
data class FeedValidators(val etag: String? = null, val lastModified: String? = null, val bodyHash: String? = null)

sealed interface FetchResult {
    /** URL every later request should use, set only when every redirect hop was permanent (301/308). */
    val permanentUrl: String?

    data class Updated(
        val parsed: FeedParseResult,
        val validators: FeedValidators,
        override val permanentUrl: String?,
        /** `itunes:new-feed-url` pointing elsewhere: the publisher moved the feed. */
        val movedTo: String?,
    ) : FetchResult

    /** 304, or a 200 whose body is byte-identical to the last one (servers without validators). */
    data class NotModified(val validators: FeedValidators, override val permanentUrl: String?) : FetchResult

    data class Failed(
        val kind: Kind,
        val message: String,
        val httpStatus: Int? = null,
        override val permanentUrl: String? = null,
    ) : FetchResult {
        /** Worth retrying on the next scheduled refresh without telling the user. */
        val transient: Boolean get() = kind == Kind.NETWORK || kind == Kind.SERVER

        enum class Kind {
            NETWORK,
            SERVER, // 429, 5xx
            CLIENT, // other 4xx
            AUTH, // 401/403
            GONE, // 410: the publisher ended the feed
            NOT_A_FEED,
            TOO_LARGE,
            TOO_MANY_REDIRECTS,
            UNSUPPORTED_URL,
        }
    }
}

/**
 * Fetches and parses a feed with conditional GET (PLAN S1-04, ADR-006).
 * - Sends `If-None-Match` / `If-Modified-Since` from the stored [FeedValidators]; 304 → [FetchResult.NotModified].
 * - Hosts without validators: an identical body (FNV-1a 64 hash) is also reported as NotModified, so the database
 *   isn't rewritten on every refresh.
 * - Follows up to [MAX_REDIRECTS] redirects, resolving relative `Location`s.
 */
class FeedFetcher(
    private val http: FeedHttp,
    private val userAgent: String,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
) {
    @Suppress("ReturnCount") // one early return per terminal outcome reads clearer than a state machine
    suspend fun fetch(url: String, validators: FeedValidators = FeedValidators()): FetchResult {
        var current = url.trim()
        var allPermanent = true
        repeat(MAX_REDIRECTS + 1) { hop ->
            if (!isWebUrl(current)) return FetchResult.Failed(Kind.UNSUPPORTED_URL, "not an http(s) URL: $current")
            val response = try {
                http.get(current, requestHeaders(validators), maxBytes)
            } catch (e: CancellationException) {
                throw e
            } catch (
                // Transports throw platform types (java.io.IOException etc.) that commonMain can't name.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                return FetchResult.Failed(
                    Kind.NETWORK,
                    e.message ?: e::class.simpleName.orEmpty(),
                    permanentUrl = moved(url, current, allPermanent),
                )
            }
            val permanentUrl = moved(url, current, allPermanent)
            when (response.status) {
                in REDIRECTS -> {
                    val location = response.headers["location"]
                        ?: return FetchResult.Failed(
                            Kind.SERVER,
                            "redirect without Location",
                            response.status,
                            permanentUrl,
                        )
                    allPermanent = allPermanent && response.status in PERMANENT
                    current = resolve(current, location.trim())
                    if (hop == MAX_REDIRECTS) {
                        return FetchResult.Failed(
                            Kind.TOO_MANY_REDIRECTS,
                            "more than $MAX_REDIRECTS redirects",
                            response.status,
                        )
                    }
                }

                HTTP_NOT_MODIFIED -> return FetchResult.NotModified(validators.updatedFrom(response), permanentUrl)

                in HTTP_OK_RANGE -> return parse(response, validators, permanentUrl, current)

                else -> return failure(response.status, permanentUrl)
            }
        }
        error("unreachable: the redirect loop returns on its last hop")
    }

    /**
     * S5-57: what stands at the start of a feed (title, author, artwork), from its first [HEAD_BYTES]: enough for a
     * list entry, where whole feeds can have megabytes. Null if it can't be read.
     */
    suspend fun head(url: String): Feed? {
        val start = FeedHttp { u, headers, _ ->
            val r = http.get(u, headers, HEAD_BYTES)
            FeedHttpResponse(r.status, r.headers, r.body.copyOf(minOf(r.body.size, HEAD_BYTES)))
        }
        return (FeedFetcher(start, userAgent).fetch(url) as? FetchResult.Updated)?.parsed?.feed
    }

    @Suppress("ReturnCount") // size check, unchanged body, not a feed, success
    private fun parse(
        response: FeedHttpResponse,
        old: FeedValidators,
        permanentUrl: String?,
        finalUrl: String,
    ): FetchResult {
        if (response.body.size > maxBytes) {
            return FetchResult.Failed(
                Kind.TOO_LARGE,
                "feed larger than ${maxBytes / MIB} MiB",
                response.status,
                permanentUrl,
            )
        }
        val validators = FeedValidators(
            etag = response.headers["etag"],
            lastModified = response.headers["last-modified"],
            bodyHash = fnv1a64(response.body),
        )
        if (old.bodyHash != null &&
            old.bodyHash == validators.bodyHash
        ) {
            return FetchResult.NotModified(validators, permanentUrl)
        }
        val parsed = try {
            FeedParser.parse(response.body)
        } catch (e: FeedParseException) {
            return FetchResult.Failed(Kind.NOT_A_FEED, e.message.orEmpty(), response.status, permanentUrl)
        }
        val newUrl = parsed.feed.newFeedUrl?.trim()?.takeIf { isWebUrl(it) && !sameUrl(it, finalUrl) }
        return FetchResult.Updated(parsed, validators, permanentUrl, newUrl)
    }

    private fun failure(status: Int, permanentUrl: String?): FetchResult.Failed {
        val kind = when {
            status == HTTP_GONE -> Kind.GONE
            status == HTTP_UNAUTHORIZED || status == HTTP_FORBIDDEN -> Kind.AUTH
            status == HTTP_TOO_MANY_REQUESTS || status >= HTTP_SERVER_ERROR -> Kind.SERVER
            else -> Kind.CLIENT
        }
        return FetchResult.Failed(kind, "HTTP $status", status, permanentUrl)
    }

    private fun requestHeaders(v: FeedValidators): Map<String, String> = buildMap {
        put("User-Agent", userAgent)
        put("Accept", ACCEPT)
        v.etag?.let { put("If-None-Match", it) }
        v.lastModified?.let { put("If-Modified-Since", it) }
    }

    /** A 304 may carry fresh validators; keep the old ones where it doesn't. */
    private fun FeedValidators.updatedFrom(r: FeedHttpResponse) =
        copy(etag = r.headers["etag"] ?: etag, lastModified = r.headers["last-modified"] ?: lastModified)

    private fun moved(original: String, current: String, allPermanent: Boolean): String? =
        current.takeIf { allPermanent && !sameUrl(it, original.trim()) }

    companion object {
        const val MAX_REDIRECTS = 5
        private const val MIB = 1 shl 20
        const val HEAD_BYTES = 64 * 1024
        const val DEFAULT_MAX_BYTES = 50 * MIB // the largest real feed in testdata is 20.8 MB
        private const val ACCEPT =
            "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.9, */*;q=0.5"
        private const val HTTP_NOT_MODIFIED = 304
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_GONE = 410
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val HTTP_SERVER_ERROR = 500
        private val HTTP_OK_RANGE = 200..299
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private val PERMANENT = setOf(301, 308)

        internal fun isWebUrl(u: String): Boolean {
            val scheme = u.substringBefore("://", "").lowercase()
            return (scheme == "http" || scheme == "https") && u.substringAfter("://").substringBefore('/').isNotBlank()
        }

        private fun sameUrl(a: String, b: String) = a.trimEnd('/') == b.trimEnd('/')

        /** RFC 3986 §5.2 for the Locations servers send: absolute, scheme-relative, absolute or relative path. */
        internal fun resolve(base: String, ref: String): String {
            if (isWebUrl(ref)) return ref
            val scheme = base.substringBefore("://")
            val afterScheme = base.substringAfter("://")
            val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            return when {
                ref.startsWith("//") -> "$scheme:$ref"

                ref.startsWith("/") -> "$scheme://$authority$ref"

                ref.startsWith("?") -> base.substringBefore('?').substringBefore('#') + ref

                else -> {
                    val path = afterScheme.removePrefix(authority).substringBefore('?').substringBefore('#')
                    "$scheme://$authority${path.substringBeforeLast('/', "")}/$ref"
                }
            }
        }

        /** FNV-1a 64-bit, hex. Change detection only, not security. */
        internal fun fnv1a64(bytes: ByteArray): String {
            var h = FNV_OFFSET
            for (b in bytes) {
                h = h xor (b.toLong() and BYTE_MASK)
                h *= FNV_PRIME
            }
            return h.toULong().toString(HEX).padStart(HASH_HEX_LENGTH, '0')
        }

        private const val FNV_OFFSET = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        private const val FNV_PRIME = 0x100000001b3L
        private const val BYTE_MASK = 0xffL
        private const val HEX = 16
        private const val HASH_HEX_LENGTH = 16
    }
}

private typealias Kind = FetchResult.Failed.Kind
