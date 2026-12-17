/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.library

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.player.feed.fetch.FeedFetcher
import app.semapod.player.feed.fetch.FeedHttp
import app.semapod.player.feed.fetch.FeedHttpResponse
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.publisher.ChapterOrigin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class PublisherImporterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val routes = mutableMapOf<String, () -> FeedHttpResponse>()
    private val requests = mutableListOf<String>()
    private var audio: File? = null

    private val http = FeedHttp { url, headers, _ ->
        requests += url
        check(headers["User-Agent"] == "SemaPod/test")
        routes[url]?.invoke() ?: FeedHttpResponse(404, emptyMap(), ByteArray(0))
    }

    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val repo = LibraryRepository(db, FeedFetcher(http, "SemaPod/test"), WallClock { 1L }, emptySet())
    private val importer = PublisherImporter(db, http, "SemaPod/test", EpisodeAudioFile { audio }, WallClock { 2L })

    @After
    fun close() = db.close()

    private fun serve(url: String, body: String, type: String = "application/json") {
        routes[url] = { FeedHttpResponse(200, mapOf("content-type" to type), body.encodeToByteArray()) }
    }

    private suspend fun subscribe(itemExtras: String): Long {
        serve(FEED, feed(itemExtras), "application/rss+xml")
        repo.subscribe(FEED)
        requests.clear()
        return db.episodeDao().forPodcast(1).single().id
    }

    @Test
    fun jsonChaptersAndPreferredTranscriptAreImportedOnce() = runTest {
        val id = subscribe(
            """<podcast:chapters url="$CH" type="application/json+chapters"/>
               <podcast:transcript url="$SRT" type="application/x-subrip"/>
               <podcast:transcript url="$JSON_T" type="application/json"/>""",
        )
        serve(
            CH,
            """{"version":"1.2.0","chapters":[{"startTime":0,"title":"Intro"},{"startTime":61.5,"title":"Main"}]}""",
        )
        serve(JSON_T, """{"segments":[{"speaker":"Ana","startTime":0,"endTime":1.5,"body":"Hello and welcome"}]}""")
        serve(SRT, srt("00:00:00,000", "00:00:01,000", "not this one"), "application/x-subrip")

        importer.ensureImported(id)

        val chapters = db.publisherDao().observeChapters(id).first()
        assertEquals(listOf("Intro", "Main"), chapters.map { it.title })
        assertEquals(61_500L, chapters[0].endMs)
        val segments = db.publisherDao().observeSegments(id).first()
        assertEquals("Hello and welcome", segments.single().text)
        assertEquals("Ana", segments.single().speaker)
        val state = db.publisherDao().importState(id)!!
        assertEquals(ChapterOrigin.JSON, state.chapters)
        assertEquals(JSON_T, state.transcriptUrl)
        assertEquals(listOf(CH, JSON_T), requests) // JSON preferred: SRT never fetched

        requests.clear()
        importer.ensureImported(id)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun serverErrorsRetryClientErrorsDoNot() = runTest {
        val id = subscribe("""<podcast:chapters url="$CH" type="application/json+chapters"/>""")
        routes[CH] = { FeedHttpResponse(503, emptyMap(), ByteArray(0)) }

        importer.ensureImported(id)
        assertFalse(db.publisherDao().importState(id)!!.chaptersJsonDone)

        routes[CH] = { throw IOException("offline") }
        importer.ensureImported(id)
        assertFalse(db.publisherDao().importState(id)!!.chaptersJsonDone)

        routes.remove(CH) // 404
        importer.ensureImported(id)
        assertTrue(db.publisherDao().importState(id)!!.chaptersJsonDone)
        requests.clear()
        importer.ensureImported(id)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun redirectsAreFollowedAndCharsetHonoured() = runTest {
        val id = subscribe("""<podcast:transcript url="$SRT" type="application/x-subrip"/>""")
        routes[SRT] = { FeedHttpResponse(302, mapOf("location" to "/moved.srt"), ByteArray(0)) }
        routes["https://cdn.example.org/moved.srt"] = {
            FeedHttpResponse(
                200,
                mapOf("content-type" to "text/plain; charset=ISO-8859-1"),
                srt("00:00:01,000", "00:00:02,000", "Grüße").toByteArray(Charsets.ISO_8859_1),
            )
        }

        importer.ensureImported(id)

        assertEquals("Grüße", db.publisherDao().observeSegments(id).first().single().text)
    }

    @Test
    fun id3ChaptersAreReadOnceTheEpisodeIsDownloaded() = runTest {
        val id = subscribe("")

        importer.ensureImported(id) // streaming only: nothing to read yet
        assertFalse(db.publisherDao().importState(id)!!.id3Checked)

        audio = tmp.newFile("1.mp3").apply { writeBytes(id3Tag("Cold open", 0, 30_000) + ByteArray(AUDIO_BYTES)) }
        importer.ensureImported(id)

        val state = db.publisherDao().importState(id)!!
        assertEquals(ChapterOrigin.ID3, state.chapters)
        assertTrue(state.id3Checked)
        assertEquals("Cold open", db.publisherDao().chapters(id).single().title)
        assertNull(state.transcriptUrl)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun podloveChaptersWithoutAJsonFileNeedNoRequest() = runTest {
        val id = subscribe(
            """<psc:chapters><psc:chapter start="0" title="Hallo"/><psc:chapter start="00:05:00" title="Thema"/>
               </psc:chapters>""",
        )

        importer.ensureImported(id)

        assertEquals(listOf("Hallo", "Thema"), db.publisherDao().chapters(id).map { it.title })
        assertEquals(ChapterOrigin.PSC, db.publisherDao().importState(id)!!.chapters)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun brokenJsonChaptersFallBackToPodlove() = runTest {
        val id = subscribe(
            """<podcast:chapters url="$CH" type="application/json+chapters"/>
               <psc:chapters><psc:chapter start="0" title="Inline"/></psc:chapters>""",
        )
        serve(CH, "<html>not json</html>")

        importer.ensureImported(id)

        assertEquals("Inline", db.publisherDao().chapters(id).single().title)
        assertEquals(ChapterOrigin.PSC, db.publisherDao().importState(id)!!.chapters)
    }

    @Test
    fun unparseableTranscriptFallsBackToTheNextCandidate() = runTest {
        val id = subscribe(
            """<podcast:transcript url="$JSON_T" type="application/json"/>
               <podcast:transcript url="$SRT" type="application/x-subrip"/>""",
        )
        serve(JSON_T, "{ not json")
        serve(SRT, srt("00:00:00,000", "00:00:01,000", "fallback"), "application/x-subrip")

        importer.ensureImported(id)

        assertEquals("fallback", db.publisherDao().observeSegments(id).first().single().text)
        assertEquals("INTERPOLATED", db.publisherDao().importState(id)!!.transcriptTiming)
    }

    /** Minimal ID3v2.3 tag with one CHAP frame holding a TIT2 sub-frame. */
    private fun id3Tag(title: String, startMs: Int, endMs: Int): ByteArray {
        fun u32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        fun frame(id: String, body: ByteArray) = id.toByteArray() + u32(body.size) + byteArrayOf(0, 0) + body
        val tit2 = frame("TIT2", byteArrayOf(0) + title.toByteArray(Charsets.ISO_8859_1))
        val chap = frame("CHAP", "c1".toByteArray() + 0 + u32(startMs) + u32(endMs) + u32(-1) + u32(-1) + tit2)
        val size = chap.size
        val syncsafe = byteArrayOf(
            (size shr 21 and 0x7F).toByte(),
            (size shr 14 and 0x7F).toByte(),
            (
                size shr 7 and
                    0x7F
                ).toByte(),
            (size and 0x7F).toByte(),
        )
        return "ID3".toByteArray() + byteArrayOf(3, 0, 0) + syncsafe + chap
    }

    private fun srt(start: String, end: String, text: String) =
        listOf("1", "$start --> $end", text, "").joinToString(LF)

    private operator fun ByteArray.plus(b: Int): ByteArray = this + byteArrayOf(b.toByte())

    private fun feed(itemExtras: String) = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:podcast="https://podcastindex.org/namespace/1.0"
             xmlns:psc="http://podlove.org/simple-chapters">
          <channel>
            <title>Ridge Talk</title>
            <item>
              <guid>e1</guid>
              <title>Episode 1</title>
              <enclosure url="https://cdn.example.org/e1.mp3" type="audio/mpeg" length="1"/>
              $itemExtras
            </item>
          </channel>
        </rss>
    """.trimIndent()

    private companion object {
        const val FEED = "https://feeds.example.org/ridge.xml"
        const val CH = "https://cdn.example.org/e1.chapters.json"
        const val SRT = "https://cdn.example.org/e1.srt"
        const val JSON_T = "https://cdn.example.org/e1.transcript.json"
        const val AUDIO_BYTES = 1024
        const val LF = "\n"
    }
}
