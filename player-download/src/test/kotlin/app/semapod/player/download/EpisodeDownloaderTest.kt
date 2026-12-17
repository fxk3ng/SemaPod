/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EpisodeDownloaderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val server = TestAudioServer()
    private val downloader = EpisodeDownloader("SemaPod-test")

    @After
    fun stop() = server.close()

    private fun part(): File = File(tmp.root, "ep.mp3.part")

    @Test
    fun downloadsWholeFileWithProgress() = runBlocking {
        val part = part()
        var lastProgress = 0L to null as Long?
        val out = downloader.download("${server.base}/ep.mp3", part, null) { d, t -> lastProgress = d to t }
        assertTrue(out is DownloadOutcome.Done)
        assertArrayEquals(server.audio, part.readBytes())
        assertEquals(TestAudioServer.SIZE.toLong() to TestAudioServer.SIZE.toLong(), lastProgress)
        assertEquals("\"v1\"", (out as DownloadOutcome.Done).validators.etag)
    }

    @Test
    fun interruptedDownloadResumesWithRangeAndIfRange() = runBlocking {
        val part = part()
        server.dropAfter = 100_000
        val first = downloader.download("${server.base}/ep.mp3", part, null)
        assertTrue("$first", first is DownloadOutcome.Failed && first.retryable)
        val kept = part.length()
        assertTrue("kept $kept", kept in 1..100_000)
        val validators = (first as DownloadOutcome.Failed).validators
        assertEquals("\"v1\"", validators?.etag)

        val second = downloader.download("${server.base}/ep.mp3", part, validators)
        assertTrue("$second", second is DownloadOutcome.Done)
        assertArrayEquals(server.audio, part.readBytes())
        assertEquals("range=bytes=$kept- ifRange=\"v1\"", server.requests.last())
    }

    @Test
    fun changedFileRestartsFromZero() = runBlocking {
        val part = part()
        server.dropAfter = 50_000
        val first = downloader.download("${server.base}/ep.mp3", part, null) as DownloadOutcome.Failed
        server.etag = "\"v2\"" // publisher replaced the file: If-Range no longer matches → 200, full body
        val second = downloader.download("${server.base}/ep.mp3", part, first.validators)
        assertTrue(second is DownloadOutcome.Done)
        assertArrayEquals(server.audio, part.readBytes()) // not old prefix + new tail
    }

    @Test
    fun withoutValidatorsAStalePartIsDiscarded() = runBlocking {
        val part = part().apply { writeBytes(ByteArray(10) { 7 }) }
        val out = downloader.download("${server.base}/ep.mp3", part, resumeFrom = null)
        assertTrue(out is DownloadOutcome.Done)
        assertArrayEquals(server.audio, part.readBytes())
        assertEquals("range=null ifRange=null", server.requests.last())
    }

    @Test
    fun followsRedirectChains() = runBlocking {
        val out = downloader.download("${server.base}/hop1", part(), null)
        assertTrue(out is DownloadOutcome.Done)
        // Kettle: six analytics redirects before the CDN; streaming followed them, downloads stopped at five.
        val prefixed = downloader.download("${server.base}/prefix1", part(), null)
        assertTrue(prefixed is DownloadOutcome.Done)
        val loop = downloader.download("${server.base}/loop", part(), null)
        assertEquals(DownloadOutcome.Kind.TOO_MANY_REDIRECTS, (loop as DownloadOutcome.Failed).kind)
    }

    @Test
    fun classifiesFailures() = runBlocking {
        val page = downloader.download("${server.base}/page", part(), null) as DownloadOutcome.Failed
        assertEquals(DownloadOutcome.Kind.NOT_AUDIO, page.kind)
        assertFalse(page.retryable)
        val missing = downloader.download("${server.base}/missing", part(), null) as DownloadOutcome.Failed
        assertEquals(404, missing.httpStatus)
        assertFalse(missing.retryable)
        val busy = downloader.download("${server.base}/busy", part(), null) as DownloadOutcome.Failed
        assertTrue(busy.retryable)
        val ftp = downloader.download("ftp://example.org/a.mp3", part(), null) as DownloadOutcome.Failed
        assertEquals(DownloadOutcome.Kind.UNSUPPORTED_URL, ftp.kind)
        val refused = downloader.download("http://127.0.0.1:1/a.mp3", part(), null) as DownloadOutcome.Failed
        assertEquals(DownloadOutcome.Kind.NETWORK, refused.kind)
        assertTrue(refused.retryable)
    }

    @Test
    fun refusesWhatWouldFillTheDisk() = runBlocking {
        val part = part()
        val full = EpisodeDownloader("SemaPod-test", freeBytes = { 400_000L }, reserveBytes = 200_000L)
        val out = full.download("${server.base}/ep.mp3", part, null) as DownloadOutcome.Failed
        assertEquals(DownloadOutcome.Kind.NO_SPACE, out.kind)
        assertFalse(out.retryable)
        assertFalse(part.exists() && part.length() > 0)
        val roomy = EpisodeDownloader("SemaPod-test", freeBytes = { 600_000L }, reserveBytes = 200_000L)
        assertTrue(roomy.download("${server.base}/ep.mp3", part, null) is DownloadOutcome.Done)
    }

    @Test
    fun validatorsArriveBeforeTheBody() = runBlocking {
        var seen: PartValidators? = null
        downloader.download("${server.base}/ep.mp3", part(), null, onValidators = { seen = it }) { _, _ ->
            assertEquals("\"v1\"", seen?.etag)
        }
        assertEquals("\"v1\"", seen?.etag)
    }

    @Test
    fun serverWithoutValidatorsStillDownloads() = runBlocking {
        val part = part()
        val out = downloader.download("${server.base}/norange.mp3", part, null) as DownloadOutcome.Done
        assertArrayEquals(server.audio, part.readBytes())
        assertEquals(null, out.validators.ifRange)
    }
}
