/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

/**
 * Local HTTP server for download tests (JDK built-in, no extra dependency). Serves [audio] at `/ep.mp3` with
 * byte ranges, and a few misbehaving variants. Every request's Range/If-Range headers are recorded.
 */
class TestAudioServer(val audio: ByteArray = Random(42).nextBytes(SIZE)) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val requests = CopyOnWriteArrayList<String>()

    /** Bytes to send before dropping the connection on the next `/ep.mp3` request (simulated network loss). */
    @Volatile var dropAfter: Int? = null

    /** Bytes to send before stalling the next `/ep.mp3` response until [release] (a download stopped mid-way). */
    @Volatile var stallAfter: Int? = null
    private val stalled = java.util.concurrent.CountDownLatch(1)

    fun release() = stalled.countDown()

    /** Served ETag; change it to simulate the publisher replacing the file. */
    @Volatile var etag = "\"v1\""

    val base: String get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.createContext("/ep.mp3") { serveAudio(it) }
        server.createContext("/norange.mp3") { ex -> send(ex, 200, audio, "audio/mpeg", withValidators = false) }
        server.createContext("/page") { ex -> send(ex, 200, "<html>Not here</html>".toByteArray(), "text/html") }
        server.createContext("/missing") { ex -> send(ex, 404, ByteArray(0), "text/plain") }
        server.createContext("/busy") { ex -> send(ex, 503, ByteArray(0), "text/plain") }
        server.createContext("/hop1") { ex -> redirect(ex, "/hop2") }
        server.createContext("/hop2") { ex -> redirect(ex, "$base/ep.mp3") }
        server.createContext("/loop") { ex -> redirect(ex, "/loop") }
        // An analytics-prefix chain like Kettle's (Podtrac → … → CDN): six hops, then the audio.
        (1..PREFIX_HOPS).forEach { i ->
            val next = if (i < PREFIX_HOPS) "/prefix${i + 1}" else "/ep.mp3"
            server.createContext("/prefix$i") { ex -> redirect(ex, next) }
        }
        server.start()
    }

    private fun serveAudio(ex: HttpExchange) {
        val range = ex.requestHeaders.getFirst("Range")
        val ifRange = ex.requestHeaders.getFirst("If-Range")
        requests += "range=$range ifRange=$ifRange"
        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull()
        if (start != null && (ifRange == null || ifRange == etag)) {
            if (start >= audio.size) {
                ex.responseHeaders.add("Content-Range", "bytes */${audio.size}")
                send(ex, 416, ByteArray(0), "audio/mpeg")
                return
            }
            ex.responseHeaders.add("Content-Range", "bytes $start-${audio.size - 1}/${audio.size}")
            send(ex, 206, audio.copyOfRange(start, audio.size), "audio/mpeg")
        } else {
            send(ex, 200, audio, "audio/mpeg")
        }
    }

    private fun send(ex: HttpExchange, status: Int, body: ByteArray, type: String, withValidators: Boolean = true) {
        ex.responseHeaders.add("Content-Type", type)
        if (withValidators) {
            ex.responseHeaders.add("ETag", etag)
            ex.responseHeaders.add("Accept-Ranges", "bytes")
        }
        val drop = dropAfter.takeIf { status == 200 || status == 206 }
        ex.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
        if (drop != null) {
            dropAfter = null
            ex.responseBody.write(body, 0, minOf(drop, body.size))
            ex.responseBody.flush()
            ex.close() // fewer bytes than Content-Length: the client sees a truncated body
            return
        }
        val stall = stallAfter.takeIf { status == 200 || status == 206 }
        if (stall != null) {
            stallAfter = null
            ex.responseBody.write(body, 0, minOf(stall, body.size))
            ex.responseBody.flush()
            stalled.await(STALL_S, java.util.concurrent.TimeUnit.SECONDS)
            runCatching { ex.responseBody.write(body, stall, body.size - stall) }
            ex.close()
            return
        }
        if (body.isNotEmpty()) ex.responseBody.write(body)
        ex.close()
    }

    private fun redirect(ex: HttpExchange, location: String) {
        ex.responseHeaders.add("Location", location)
        ex.sendResponseHeaders(302, -1)
        ex.close()
    }

    override fun close() = server.stop(0)

    companion object {
        const val SIZE = 300_000
        const val PREFIX_HOPS = 6
        private const val STALL_S = 10L
    }
}
