/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed.fetch

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * [FeedHttp] on HttpURLConnection: no extra dependency, transparent gzip, platform TLS and proxy settings.
 * Redirects are left to [FeedFetcher]. Credentials in the URL (`https://user:pass@host/feed`, used by some private
 * feeds) become a Basic `Authorization` header, because HttpURLConnection ignores URL user-info.
 */
class UrlConnectionFeedHttp(
    private val connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = READ_TIMEOUT_MS,
) : FeedHttp {
    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): FeedHttpResponse =
        withContext(Dispatchers.IO) {
            val uri = URI(url)
            val userInfo = uri.rawUserInfo
            val target = if (userInfo == null) {
                URL(url)
            } else {
                URI(uri.scheme, null, uri.host, uri.port, uri.rawPath, uri.rawQuery, null).toURL()
            }
            val conn = target.openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                if (userInfo != null) {
                    val token = Base64.encodeToString(
                        java.net.URLDecoder.decode(userInfo, "UTF-8").toByteArray(),
                        Base64.NO_WRAP,
                    )
                    conn.setRequestProperty("Authorization", "Basic $token")
                }
                val status = conn.responseCode
                val responseHeaders = conn.headerFields
                    .filterKeys { it != null }
                    .mapKeys { it.key.lowercase() }
                    .mapValues { it.value.lastOrNull().orEmpty() }
                val stream = if (status >= HTTP_ERROR) conn.errorStream else conn.inputStream
                val body = stream?.use { it.readAtMost(maxBytes + 1) } ?: ByteArray(0)
                FeedHttpResponse(status, responseHeaders, body)
            } finally {
                conn.disconnect()
            }
        }

    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(BUFFER_BYTES)
        while (out.size() < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val HTTP_ERROR = 400
        const val BUFFER_BYTES = 64 * 1024
    }
}
