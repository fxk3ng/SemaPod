/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

/**
 * Minimal HTTP GET seam, so the client is testable on host and stays platform-free. The Android implementation
 * is [UrlConnectionTransport]. S1-04 may promote this to a shared networking module for feed fetching.
 */
fun interface HttpTransport {
    /** Returns any HTTP status; throws only for transport failures (DNS, TLS, timeout). */
    suspend fun get(url: String, headers: Map<String, String>): HttpResponse
}

class HttpResponse(
    val status: Int,
    val body: String,
    /** `Retry-After` in seconds, when the server says how long to wait. */
    val retryAfterS: Long? = null,
)

/** RFC 3986 percent-encoding of a query value (UTF-8; only unreserved ASCII characters stay literal). */
internal fun encodeQueryValue(value: String): String = buildString {
    for (b in value.encodeToByteArray()) {
        val v = b.toInt() and BYTE_MASK
        val c = v.toChar()
        if (v < ASCII_LIMIT && (c.isLetterOrDigit() || c in "-_.~")) {
            append(c)
        } else {
            append('%').append(HEX[v shr NIBBLE_BITS]).append(HEX[v and NIBBLE_MASK])
        }
    }
}

private const val HEX = "0123456789ABCDEF"
private const val BYTE_MASK = 0xFF
private const val ASCII_LIMIT = 0x80
private const val NIBBLE_BITS = 4
private const val NIBBLE_MASK = 0xF
