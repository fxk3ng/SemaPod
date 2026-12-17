/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Validators of a partial file; a resume is only attempted with one of them (`If-Range`). */
data class PartValidators(val etag: String?, val lastModified: String?) {
    val ifRange: String? get() = etag ?: lastModified
}

sealed interface DownloadOutcome {
    data class Done(val bytes: Long, val validators: PartValidators) : DownloadOutcome

    data class Failed(
        val kind: Kind,
        val message: String,
        val retryable: Boolean,
        val httpStatus: Int? = null,
        /** What to send with the next attempt's `If-Range`; null → restart from 0. */
        val validators: PartValidators? = null,
    ) : DownloadOutcome

    enum class Kind { NETWORK, HTTP, NOT_AUDIO, TOO_MANY_REDIRECTS, UNSUPPORTED_URL, NO_SPACE }
}

/**
 * Fetches one enclosure into [part] (ADR-008). Resumes with `Range` + `If-Range` when the previous attempt left
 * a partial file and the server gave a validator; a 200 instead of 206 means the file changed, so it restarts.
 * Redirects are followed here (HttpURLConnection won't cross http↔https, and podcast CDNs chain trackers).
 * Pure JVM (no Android types) so it's unit-tested against a local HTTP server.
 */
@Suppress("UsableSpace") // the default is for tests; the app passes StorageManager's allocatable bytes
class EpisodeDownloader(
    private val userAgent: String,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    /** Free bytes where the file goes; a test fakes a full disk. */
    private val freeBytes: (File) -> Long = { it.usableSpace },
    /** What a download must leave free on the phone (S5-02): a full disk breaks far more than SemaPod. */
    private val reserveBytes: Long = DEFAULT_RESERVE_BYTES,
) {
    /**
     * [onProgress] gets (bytes on disk, total or null); called often, throttle on the caller side. [onValidators]
     * gets the response's validators before the body arrives, so a cancelled attempt can still be resumed.
     */
    suspend fun download(
        url: String,
        part: File,
        resumeFrom: PartValidators?,
        onValidators: (PartValidators?) -> Unit = {},
        onProgress: (Long, Long?) -> Unit = { _, _ -> },
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        if (resumeFrom?.ifRange == null) part.delete()
        val offset = if (part.exists()) part.length() else 0L
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            if (!isWebUrl(current)) {
                return@withContext DownloadOutcome.Failed(DownloadOutcome.Kind.UNSUPPORTED_URL, current, false)
            }
            val connection = try {
                open(current, offset, resumeFrom)
            } catch (e: IOException) {
                return@withContext network(e, null)
            }
            try {
                val status = connection.responseCode
                val location = connection.getHeaderField("Location")
                if (status in REDIRECTS && location != null) {
                    current = URI(current).resolve(location.trim()).toString()
                    return@repeat
                }
                return@withContext receive(connection, status, part, offset, onValidators, onProgress)
            } catch (e: IOException) {
                return@withContext network(e, validatorsOf(connection))
            } finally {
                connection.disconnect()
            }
        }
        DownloadOutcome.Failed(DownloadOutcome.Kind.TOO_MANY_REDIRECTS, url, retryable = false)
    }

    private fun open(url: String, offset: Long, resumeFrom: PartValidators?): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            setRequestProperty("User-Agent", userAgent)
            // Byte offsets must refer to the stored representation, so no transparent gzip.
            setRequestProperty("Accept-Encoding", "identity")
            if (offset > 0 && resumeFrom?.ifRange != null) {
                setRequestProperty("Range", "bytes=$offset-")
                setRequestProperty("If-Range", resumeFrom.ifRange)
            }
        }

    @Suppress("ReturnCount") // stop before writing / I/O error / finished
    private suspend fun receive(
        c: HttpURLConnection,
        status: Int,
        part: File,
        offset: Long,
        onValidators: (PartValidators?) -> Unit,
        onProgress: (Long, Long?) -> Unit,
    ): DownloadOutcome {
        val append = when (val plan = startPlan(c, status, part, offset)) {
            is Plan.Stop -> return plan.outcome
            is Plan.Write -> plan.append
        }
        val validators = validatorsOf(c)
        val total = totalOf(c, status, offset)
        noRoom(part, total?.minus(if (append) offset else 0L))?.let { return it }
        onValidators(validators)
        val done = try {
            copyBody(c, part, append, if (append) offset else 0L) { onProgress(it, total) }
        } catch (e: IOException) {
            return network(e, validators)
        }
        return if (total != null && done != total) {
            DownloadOutcome.Failed(
                DownloadOutcome.Kind.NETWORK,
                "Connection closed at $done of $total bytes",
                retryable = true,
                validators = validators,
            )
        } else {
            DownloadOutcome.Done(done, validators ?: PartValidators(null, null))
        }
    }

    private sealed interface Plan {
        data class Write(val append: Boolean) : Plan

        data class Stop(val outcome: DownloadOutcome) : Plan
    }

    /** Append to [part] (206 at our offset), start over (200), or stop with an outcome. */
    private fun startPlan(c: HttpURLConnection, status: Int, part: File, offset: Long): Plan {
        val type = c.contentType?.lowercase()
        val isPage = type != null && (type.startsWith("text/html") || type.startsWith("application/xhtml"))
        return when {
            status == HTTP_RANGE_NOT_SATISFIABLE -> Plan.Stop(restart("HTTP 416", part))

            status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL -> Plan.Stop(
                DownloadOutcome.Failed(
                    DownloadOutcome.Kind.HTTP,
                    "HTTP $status",
                    retryable = status >= HttpURLConnection.HTTP_INTERNAL_ERROR || status in RETRYABLE_4XX,
                    httpStatus = status,
                ),
            )

            isPage -> Plan.Stop(
                DownloadOutcome.Failed(DownloadOutcome.Kind.NOT_AUDIO, "Got a web page ($type)", retryable = false),
            )

            status == HttpURLConnection.HTTP_OK -> Plan.Write(append = false)

            // 206 — Content-Range: bytes <start>-<end>/<total>
            contentRangeStart(c) == offset -> Plan.Write(append = true)

            else -> Plan.Stop(restart("Content-Range start ${contentRangeStart(c)} ≠ $offset", part))
        }
    }

    private fun contentRangeStart(c: HttpURLConnection): Long? =
        c.getHeaderField("Content-Range")?.substringAfter("bytes ")?.substringBefore('-')?.trim()?.toLongOrNull()

    /** Streams the body into [part]; returns the bytes on disk afterwards. Cancellable between chunks. */
    private suspend fun copyBody(
        c: HttpURLConnection,
        part: File,
        append: Boolean,
        start: Long,
        onBytes: (Long) -> Unit,
    ): Long {
        var done = start
        c.inputStream.use { input ->
            FileOutputStream(part, append).use { out ->
                val buffer = ByteArray(BUFFER_BYTES)
                var n = input.read(buffer)
                while (n >= 0) {
                    currentCoroutineContext().ensureActive()
                    out.write(buffer, 0, n)
                    done += n
                    onBytes(done)
                    n = input.read(buffer)
                }
            }
        }
        return done
    }

    /** A failure when the rest of the file would eat into [reserveBytes]; unknown sizes are let through. */
    private fun noRoom(part: File, remaining: Long?): DownloadOutcome.Failed? {
        val free = remaining?.let { freeBytes(part.absoluteFile.parentFile ?: part.absoluteFile) }
        return if (remaining == null || free == null || free - remaining >= reserveBytes) {
            null
        } else {
            DownloadOutcome.Failed(
                DownloadOutcome.Kind.NO_SPACE,
                "Needs ${remaining / BYTES_PER_MB} MB, ${free / BYTES_PER_MB} MB free",
                retryable = false,
            )
        }
    }

    /** The server can't continue this partial file: drop it and let the next attempt start over. */
    private fun restart(reason: String, part: File): DownloadOutcome {
        part.delete()
        return DownloadOutcome.Failed(DownloadOutcome.Kind.HTTP, "$reason; restarting", retryable = true)
    }

    private fun network(e: IOException, validators: PartValidators?): DownloadOutcome.Failed {
        val message = e.message ?: e.javaClass.simpleName
        val noSpace = message.contains("ENOSPC") || message.contains("No space", ignoreCase = true)
        return DownloadOutcome.Failed(
            kind = if (noSpace) DownloadOutcome.Kind.NO_SPACE else DownloadOutcome.Kind.NETWORK,
            message = message,
            retryable = !noSpace,
            validators = validators,
        )
    }

    private fun validatorsOf(c: HttpURLConnection): PartValidators? {
        val etag = c.getHeaderField("ETag")?.takeUnless { it.startsWith("W/") } // weak tags can't do ranges
        val lastModified = c.getHeaderField("Last-Modified")
        return if (etag == null && lastModified == null) null else PartValidators(etag, lastModified)
    }

    private fun totalOf(c: HttpURLConnection, status: Int, offset: Long): Long? =
        if (status == HttpURLConnection.HTTP_PARTIAL) {
            c.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
                ?: c.contentLengthLong.takeIf { it >= 0 }?.plus(offset)
        } else {
            c.contentLengthLong.takeIf { it >= 0 }
        }

    companion object {
        /**
         * Like ExoPlayer's streaming (DefaultHttpDataSource: 20). Hosts chain analytics prefixes: a Kettle episode
         * goes Podtrac → pdst.fm → pscrb.fm → pscrb.fm → mgln.ai → Megaphone → CDN, 6 hops (2026-12-06), so 5
         * made downloads fail while streaming worked.
         */
        const val MAX_REDIRECTS = 20
        const val DEFAULT_CONNECT_TIMEOUT_MS = 15_000
        const val DEFAULT_READ_TIMEOUT_MS = 30_000
        const val DEFAULT_RESERVE_BYTES = 512L * 1024 * 1024
        private const val BYTES_PER_MB = 1024L * 1024
        private const val BUFFER_BYTES = 64 * 1024
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private val RETRYABLE_4XX = setOf(408, 429)

        fun isWebUrl(url: String): Boolean = url.startsWith("https://", true) || url.startsWith("http://", true)
    }
}
