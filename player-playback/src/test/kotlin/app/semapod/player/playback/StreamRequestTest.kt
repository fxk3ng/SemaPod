/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** S5-35: what an audio host sees of a stream. */
@RunWith(RobolectricTestRunner::class)
class StreamRequestTest {
    private val streams = StreamCache(ApplicationProvider.getApplicationContext())
    private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())

    @After
    fun close() {
        server.close()
        streams.cache.release()
    }

    @Test
    fun theHostSeesTheAppAndNotThePhone() {
        val request = CompletableFuture<List<String>>()
        val response = listOf("HTTP/1.1 200 OK", "Content-Length: 3", "", "abc").joinToString("\r\n")
        thread {
            server.accept().use { socket ->
                val reader = socket.getInputStream().bufferedReader()
                val lines = reader.lineSequence().takeWhile { it.isNotEmpty() }.toList()
                socket.getOutputStream().write(response.toByteArray())
                request.complete(lines)
            }
        }
        val source = streams.playback().createDataSource()
        val url = "http://${server.inetAddress.hostAddress}:${server.localPort}/a.mp3"
        assertEquals(3L, source.open(DataSpec.Builder().setUri(Uri.parse(url)).setKey("k").build()))
        source.close()

        val headers = request.get(5, TimeUnit.SECONDS).drop(1).associate {
            it.substringBefore(':').lowercase() to it.substringAfter(':').trim()
        }
        assertTrue(headers.toString(), headers.getValue("user-agent").matches(Regex("SemaPod(/[0-9.]+)?")))
        val http = setOf("user-agent", "accept-encoding", "accept", "host", "connection", "range")
        assertEquals("nothing beyond what HTTP needs", emptySet<String>(), headers.keys - http)
    }
}
