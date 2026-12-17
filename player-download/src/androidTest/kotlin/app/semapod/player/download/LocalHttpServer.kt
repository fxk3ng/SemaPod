/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Minimal HTTP/1.1 server for on-device tests (Android has no JDK HttpServer). Serves [body] at `/ep.mp3` with
 * byte ranges and an ETag; [dropAfter] cuts the next response short to simulate a lost connection.
 */
class LocalHttpServer(private val body: ByteArray) : AutoCloseable {
    private val socket = ServerSocket(0, BACKLOG, InetAddress.getByName("127.0.0.1"))
    val requests = CopyOnWriteArrayList<String>()

    @Volatile var dropAfter: Int? = null

    val url: String get() = "http://127.0.0.1:${socket.localPort}/ep.mp3"

    init {
        thread(isDaemon = true, name = "local-http") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: SocketException) {
                    break
                }
                thread(isDaemon = true) { client.use(::serve) }
            }
        }
    }

    private fun serve(client: Socket) {
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
        val requestLine = reader.readLine() ?: return
        val headers = generateSequence { reader.readLine()?.takeIf { it.isNotEmpty() } }
            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val range = headers["range"]
        requests += "$requestLine range=$range ifRange=${headers["if-range"]}"
        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull()
            ?.takeIf { headers["if-range"] == null || headers["if-range"] == ETAG }
        val slice = if (start != null) body.copyOfRange(start, body.size) else body
        val head = buildString {
            append(if (start != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: audio/mpeg\r\n")
            append("ETag: $ETAG\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (start != null) append("Content-Range: bytes $start-${body.size - 1}/${body.size}\r\n")
            append("Content-Length: ${slice.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = client.getOutputStream()
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        val drop = dropAfter
        dropAfter = null
        out.write(slice, 0, drop?.coerceAtMost(slice.size) ?: slice.size)
        out.flush()
    }

    override fun close() = socket.close()

    companion object {
        const val ETAG = "\"device-v1\""
        private const val BACKLOG = 8
    }
}
