/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.library

import app.semapod.player.feed.fetch.FeedHttp
import app.semapod.sema.core.publisher.ChaptersJson
import app.semapod.sema.core.publisher.Id3Chapters
import app.semapod.sema.core.publisher.PublisherFormatException
import app.semapod.sema.core.publisher.PublisherTranscript
import app.semapod.sema.core.publisher.Transcripts
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.EpisodeTranscriptEntity
import app.semapod.sema.data.publisher.ChapterOrigin
import app.semapod.sema.data.publisher.PublisherChapterEntity
import app.semapod.sema.data.publisher.PublisherImportEntity
import app.semapod.sema.data.publisher.PublisherSegmentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.Charset

/** The downloaded audio file of an episode, if any (S1-05); ID3 chapters are only read from local files. */
fun interface EpisodeAudioFile {
    suspend fun file(episodeId: Long): File?
}

/**
 * Imports publisher chapters and transcripts for one episode into the DB (PLAN S1-07, ADR-009).
 *
 * - **Chapters:** the feed's P2.0 JSON file first; else the ID3 CHAP frames of the downloaded file. A stream-only
 *   episode is checked again once it has been downloaded.
 * - **Transcript:** the feed's `podcast:transcript` candidates in [Transcripts.PREFERENCE] order; the first that
 *   parses to at least one segment wins.
 * - Each part is fetched once. Network errors and 5xx leave it open for the next call; 4xx and unparseable files
 *   close it (they won't fix themselves between two plays).
 *
 * Requests go only to URLs the publisher put in its feed, with the same generic User-Agent as feed refreshes.
 */
class PublisherImporter(
    private val db: SemaPodDatabase,
    private val http: FeedHttp,
    private val userAgent: String,
    private val audioFile: EpisodeAudioFile,
    private val clock: WallClock,
) {
    private val dao = db.publisherDao()
    private val mutex = Mutex()

    /** Runs whatever is still missing for [episodeId]; cheap when everything is done. */
    suspend fun ensureImported(episodeId: Long) = mutex.withLock {
        val episode = db.episodeDao().get(episodeId) ?: return@withLock
        val prev = dao.importState(episodeId)
        if (prev?.isComplete() == true) return@withLock
        val run = Run(episode, prev)
        run.chaptersFromJson()
        run.chaptersInline()
        run.chaptersFromId3()
        run.transcript()
        val next = run.state(clock.nowMs())
        // A stream-only episode without chapters passes through here on every play: write only real changes.
        val stateChanged = prev == null || next.copy(importedAtMs = prev.importedAtMs) != prev
        if (stateChanged || run.chapters != null || run.segments != null) dao.save(next, run.chapters, run.segments)
    }

    private inner class Run(private val episode: EpisodeEntity, prev: PublisherImportEntity?) {
        var origin = prev?.chapters ?: ChapterOrigin.NONE
        var jsonDone = prev?.chaptersJsonDone ?: false
        var id3Checked = prev?.id3Checked ?: false
        var transcriptDone = prev?.transcriptDone ?: false
        var transcriptUrl = prev?.transcriptUrl
        var timing = prev?.transcriptTiming
        var error: String? = null
        var chapters: List<PublisherChapterEntity>? = null
        var segments: List<PublisherSegmentEntity>? = null

        suspend fun chaptersFromJson() {
            if (jsonDone) return
            val url = episode.chaptersUrl
            if (url == null) {
                jsonDone = true
                return
            }
            when (val r = fetchText(url, CHAPTERS_MAX_BYTES)) {
                is Fetched.Ok -> {
                    jsonDone = true
                    try {
                        val parsed = ChaptersJson.parse(r.text)
                        if (parsed.isNotEmpty()) {
                            chapters = parsed.map { it.toEntity(episode.id) }
                            origin = ChapterOrigin.JSON
                        }
                    } catch (e: PublisherFormatException) {
                        error = e.message
                    }
                }

                is Fetched.Permanent -> {
                    jsonDone = true
                    error = r.message
                }

                is Fetched.Transient -> error = r.message
            }
        }

        /** Podlove chapters from the feed item: when there's no P2.0 file, or it was unusable. */
        fun chaptersInline() {
            val json = episode.inlineChaptersJson
            if (origin != ChapterOrigin.NONE || !jsonDone || json == null) return
            val parsed = try {
                ChaptersJson.parse(json)
            } catch (e: PublisherFormatException) {
                error = e.message
                emptyList()
            }
            if (parsed.isNotEmpty()) {
                chapters = parsed.map { it.toEntity(episode.id) }
                origin = ChapterOrigin.PSC
            }
        }

        suspend fun chaptersFromId3() {
            if (origin != ChapterOrigin.NONE || id3Checked) return
            val file = audioFile.file(episode.id) ?: return
            id3Checked = true
            val parsed = withContext(Dispatchers.IO) { readId3Tag(file) }?.let(Id3Chapters::parse).orEmpty()
            if (parsed.isNotEmpty()) {
                chapters = parsed.map { it.toEntity(episode.id) }
                origin = ChapterOrigin.ID3
            }
        }

        suspend fun transcript() {
            if (transcriptDone) return
            var transient = false
            for (candidate in ranked(db.episodeDao().transcripts(episode.id))) {
                when (val r = fetchText(candidate.url, TRANSCRIPT_MAX_BYTES)) {
                    is Fetched.Ok -> parse(r.text, candidate)?.let {
                        accept(candidate, it)
                        return
                    }

                    is Fetched.Permanent -> error = r.message

                    is Fetched.Transient -> {
                        error = r.message
                        transient = true
                    }
                }
            }
            transcriptDone = !transient
        }

        private fun parse(text: String, c: EpisodeTranscriptEntity): PublisherTranscript? = try {
            Transcripts.parse(text, c.type, c.url).takeIf { it.segments.isNotEmpty() }
        } catch (e: PublisherFormatException) {
            error = e.message
            null
        }

        private fun accept(c: EpisodeTranscriptEntity, t: PublisherTranscript) {
            transcriptDone = true
            transcriptUrl = c.url
            timing = t.timing.name
            segments = t.segments.mapIndexed { i, s ->
                PublisherSegmentEntity(episode.id, i, s.startMs, s.endMs, s.text, s.speaker)
            }
        }

        fun state(now: Long) = PublisherImportEntity(
            episodeId = episode.id,
            chapters = origin,
            chaptersJsonDone = jsonDone,
            id3Checked = id3Checked,
            transcriptDone = transcriptDone,
            transcriptUrl = transcriptUrl,
            transcriptTiming = timing,
            importedAtMs = now,
            lastError = error,
        )
    }

    private sealed interface Fetched {
        data class Ok(val text: String) : Fetched

        data class Permanent(val message: String) : Fetched

        data class Transient(val message: String) : Fetched
    }

    /** GET with manual redirects (FeedHttp leaves them to the caller), size cap and charset from Content-Type. */
    @Suppress("ReturnCount") // one exit per outcome: ok, client error, server error, too many hops, I/O failure
    private suspend fun fetchText(start: String, maxBytes: Int): Fetched {
        var url = start
        repeat(MAX_REDIRECTS + 1) {
            val r = try {
                http.get(url, mapOf("User-Agent" to userAgent), maxBytes)
            } catch (e: IOException) {
                return Fetched.Transient("${e::class.simpleName}: ${e.message}")
            } catch (e: URISyntaxException) {
                return Fetched.Permanent("bad URL: ${e.reason}")
            } catch (e: IllegalArgumentException) {
                return Fetched.Permanent("bad URL: ${e.message}") // URL parsing inside the HTTP client
            }
            when (r.status) {
                in HTTP_OK_RANGE -> {
                    if (r.body.size > maxBytes) return Fetched.Permanent("larger than $maxBytes bytes")
                    return Fetched.Ok(decode(r.body, r.headers["content-type"]))
                }

                in HTTP_REDIRECT_RANGE -> {
                    val location = r.headers["location"] ?: return Fetched.Permanent("redirect without Location")
                    url = try {
                        URI(url).resolve(location).toString()
                    } catch (e: URISyntaxException) {
                        return Fetched.Permanent("bad redirect: ${e.reason}")
                    }
                }

                in HTTP_SERVER_ERROR_RANGE, HTTP_TOO_MANY_REQUESTS -> return Fetched.Transient("HTTP ${r.status}")

                else -> return Fetched.Permanent("HTTP ${r.status}")
            }
        }
        return Fetched.Permanent("more than $MAX_REDIRECTS redirects")
    }

    private fun ranked(candidates: List<EpisodeTranscriptEntity>): List<EpisodeTranscriptEntity> =
        candidates.sortedBy { c ->
            Transcripts.formatOf(c.type, c.url)?.let { Transcripts.PREFERENCE.indexOf(it) }
                ?: Transcripts.PREFERENCE.size
        }

    companion object {
        /** As for audio downloads (EpisodeDownloader): hosts chain analytics redirects. */
        const val MAX_REDIRECTS = 20
        private const val MIB = 1 shl 20
        const val CHAPTERS_MAX_BYTES = 2 * MIB
        const val TRANSCRIPT_MAX_BYTES = 16 * MIB

        /** Embedded artwork can make tags large; CHAP frames beyond this are skipped. */
        const val ID3_MAX_BYTES = 8 * MIB
        private val HTTP_OK_RANGE = 200..299
        private val HTTP_REDIRECT_RANGE = 300..399
        private val HTTP_SERVER_ERROR_RANGE = 500..599
        private const val HTTP_TOO_MANY_REQUESTS = 429

        internal fun decode(body: ByteArray, contentType: String?): String {
            val name = contentType?.split(';')?.map { it.trim() }
                ?.firstOrNull { it.startsWith("charset=", ignoreCase = true) }
                ?.substringAfter('=')?.trim('"', ' ')
            val charset = name?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
            return String(body, charset)
        }

        /** The ID3v2 tag at the start of [file], capped at [ID3_MAX_BYTES]; null without a tag. */
        internal fun readId3Tag(file: File): ByteArray? = file.inputStream().buffered().use { input ->
            val header = ByteArray(Id3Chapters.HEADER_BYTES)
            if (input.readFully(header) < header.size) return@use null
            val size = Id3Chapters.tagSize(header) ?: return@use null
            val tag = ByteArray(minOf(size, ID3_MAX_BYTES))
            header.copyInto(tag)
            val read = input.readFully(tag, Id3Chapters.HEADER_BYTES)
            tag.copyOf(Id3Chapters.HEADER_BYTES + read)
        }

        private fun java.io.InputStream.readFully(buf: ByteArray, from: Int = 0): Int {
            var n = from
            while (n < buf.size) {
                val r = read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            return n - from
        }
    }
}

/** Nothing left to try: chapters and transcript settled, and ID3 read unless JSON chapters made it moot. */
private fun PublisherImportEntity.isComplete(): Boolean {
    val chaptersSettled = chaptersJsonDone && (chapters != ChapterOrigin.NONE || id3Checked)
    return chaptersSettled && transcriptDone
}

private fun app.semapod.sema.core.publisher.Chapter.toEntity(episodeId: Long) =
    PublisherChapterEntity(episodeId, startMs, endMs, title, url, imageUrl, toc)
