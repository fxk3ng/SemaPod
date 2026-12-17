/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

class FeedParserTest {
    private fun parse(xml: String) = FeedParser.parse(xml).feed

    @Test
    fun fullPodcasting20Feed() {
        val f = parse(Fixtures.FULL_P20)
        assertEquals("Ridge Talk", f.title)
        assertEquals("en-US", f.language)
        assertEquals("Anna Example", f.author)
        assertEquals("Ridge Media", f.ownerName)
        assertEquals("https://example.org/cover.jpg", f.imageUrl)
        assertEquals(false, f.explicit)
        assertEquals("serial", f.type)
        assertEquals(listOf("Sports", "Wilderness"), f.categories)
        assertEquals("https://new.example.org/ridge.xml", f.newFeedUrl)
        assertEquals("https://feeds.example.org/ridge.xml", f.selfUrl)
        assertEquals("https://feeds.example.org/ridge.xml?page=2", f.nextPageUrl)
        assertEquals("917393e3-1b1e-5cef-ace4-edaa54e1f810", f.podcastGuid)
        assertEquals(true, f.locked)
        assertEquals(
            listOf(
                Funding("https://example.org/support", "Support the show"),
                Funding("https://example.org/tip", "Leave a tip"),
            ),
            f.funding,
        )
        assertEquals("host", f.persons.single().role)
        assertEquals(
            listOf(
                RemotePodcast("https://feeds.example.org/valley.xml", "0b1c", "Valley Voices"),
                RemotePodcast(null, "2d3e", null),
            ),
            f.podroll,
        )
        assertEquals(License("cc-by-4.0", "https://creativecommons.org/licenses/by/4.0/"), f.license)

        val e = f.episodes[0]
        assertEquals("ridge-012", e.stableId)
        assertEquals(1_764_657_000_000, e.pubDateEpochMs)
        assertEquals(Enclosure("https://cdn.example.org/012.mp3", 48_211_234, "audio/mpeg"), e.enclosure)
        assertEquals(3723L, e.durationSeconds)
        assertEquals(2, e.season)
        assertEquals(12, e.episode)
        assertEquals("Wind, maps and a wrong turn.", e.summary)
        assertTrue(e.contentHtml!!.startsWith("<p>Show notes with <a href"))
        assertEquals(listOf("text/vtt", "application/json"), e.transcripts.map { it.type })
        assertEquals("en-US", e.transcripts[0].language)
        assertEquals("https://example.org/012-chapters.json", e.chapters?.url)
        assertEquals(listOf("guest" to "cast", "host" to "cast"), e.persons.map { it.role to it.group })
        assertEquals(listOf(Soundbite(73.0, 60.0, "The wrong fork")), e.soundbites)
        assertEquals("https://social.example.org/@anna/12", e.commentsUrl)

        val trailer = f.episodes[1]
        assertEquals("trailer", trailer.episodeType)
        assertEquals(1_741_194_000_000, trailer.pubDateEpochMs) // no seconds, named zone PST
        assertNull(trailer.enclosure?.lengthBytes) // length="0" means unknown
        assertEquals(95L, trailer.durationSeconds)
    }

    @Test
    fun podloveSimpleChapters() {
        val xml = """<rss version="2.0" xmlns:psc="http://podlove.org/simple-chapters"><channel><title>P</title>
            <item><title>Folge 1</title><enclosure url="https://e.org/1.mp3" type="audio/mpeg"/>
              <psc:chapters version="1.2">
                <psc:chapter start="00:12:01.5" title="Zweites Thema" href="https://e.org/x"/>
                <psc:chapter start="0" title="Begrüßung" image="https://e.org/i.jpg"/>
                <psc:chapter start="1:02" title="Erstes Thema"/>
                <psc:chapter start="bad" title="kaputt"/>
                <psc:chapter start="00:30:00"/>
              </psc:chapters>
            </item></channel></rss>"""
        val chapters = parse(xml).episodes.single().inlineChapters
        assertEquals(listOf("Begrüßung", "Erstes Thema", "Zweites Thema"), chapters.map { it.title })
        assertEquals(listOf(0L, 62_000L, 721_500L), chapters.map { it.startMs })
        assertEquals("https://e.org/i.jpg", chapters[0].imageUrl)
        assertEquals("https://e.org/x", chapters[2].href)
    }

    @Test
    fun undeclaredHtmlEntitiesAndBareAmpersands() {
        val f = parse(Fixtures.HTML_ENTITIES)
        assertEquals("Q&A Hour – Café Edition", f.title)
        assertEquals("Fish & Chips & more; 3 < 5 &unknown; 🎙", f.description)
        assertEquals("Tom & Jerry…", f.episodes.single().title)
        assertEquals("https://e.org/a.mp3?x=1&y=2", f.episodes.single().enclosure?.url)
    }

    @Test
    fun prefixesWithoutNamespaceDeclarations() {
        val f = parse(Fixtures.UNDECLARED_PREFIXES)
        assertEquals("Someone", f.author)
        assertEquals("https://e.org/c.png", f.imageUrl)
        assertEquals(750L, f.episodes.single().durationSeconds)
        assertEquals("application/x-subrip", f.episodes.single().transcripts.single().type)
    }

    @Test
    fun windows1252AndLatin1Bytes() {
        val head = """<?xml version="1.0" encoding="windows-1252"?><rss><channel><title>""".encodeToByteArray()
        val body = byteArrayOf(0x93.toByte(), 'Q'.code.toByte(), 0x94.toByte(), ' '.code.toByte(), 0x80.toByte())
        val tail = "</title><item><title>x</title></item></channel></rss>".encodeToByteArray()
        val r = FeedParser.parse(head + body + tail)
        assertEquals("windows-1252", r.encoding)
        assertEquals("“Q” €", r.feed.title)

        val latin = "<?xml version='1.0' encoding='ISO-8859-1'?><rss><channel><title>".encodeToByteArray() +
            byteArrayOf(0xC4.toByte(), 0xF6.toByte(), 0xFC.toByte(), 0xDF.toByte()) + tail
        assertEquals("Äöüß", FeedParser.parse(latin).feed.title)
    }

    @Test
    fun byteOrderMarks() {
        val xml = "<rss><channel><title>BOM ✓</title><item><title>x</title></item></channel></rss>"
        val utf8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + xml.encodeToByteArray()
        assertEquals("BOM ✓", FeedParser.parse(utf8).feed.title)
        val utf16 =
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
                xml.flatMap { listOf((it.code and 0xFF).toByte(), (it.code shr 8).toByte()) }
        assertEquals("BOM ✓", FeedParser.parse(utf16).feed.title)
    }

    @Test
    fun unescapedHtmlInDescriptionIsKeptAsMarkup() {
        val e = parse(Fixtures.UNESCAPED_HTML).episodes.single()
        val html = assertNotNull(e.contentHtml)
        assertTrue(html.contains("<b>bold</b>"), html)
        assertTrue(html.contains("<a href=\"https://e.org\">link</a>"), html)
        assertEquals("https://e.org/2.mp3", e.enclosure?.url) // survived the unclosed <p> and the stray </span>
    }

    @Test
    fun atomFeed() {
        val f = parse(Fixtures.ATOM)
        assertEquals("Atom Cast", f.title)
        assertEquals("de-DE", f.language)
        assertEquals("Felix Muster", f.author)
        assertEquals("https://example.de/logo.png", f.imageUrl)
        assertEquals("https://example.de/atom.xml", f.selfUrl)
        val e = f.episodes.first()
        assertEquals(Enclosure("https://example.de/1.mp3", 1337, "audio/mpeg"), e.enclosure)
        assertEquals(1_748_772_000_000, e.pubDateEpochMs)
        assertEquals("https://example.de/1", e.link)
        assertEquals(3600L, e.durationSeconds)
        assertEquals(1_764_460_800_000, f.episodes[1].pubDateEpochMs) // falls back to <updated>
    }

    @Test
    fun rss10Rdf() {
        val f = parse(Fixtures.RDF)
        assertEquals("Old School", f.title)
        assertEquals(915_184_800_000, f.episodes.single().pubDateEpochMs)
    }

    @Test
    fun enclosureEdgeCasesAndStableIds() {
        val r = FeedParser.parse(Fixtures.ENCLOSURE_EDGE_CASES)
        val eps = r.feed.episodes
        assertEquals(3, eps.size) // the item with neither title nor media is dropped
        assertTrue(r.warnings.any { "without title or media" in it })
        assertEquals("https://e.org/ep.mp3", eps[0].enclosure?.url) // audio preferred over the image
        assertEquals("https://e.org/ep.mp3", eps[0].stableId)
        assertEquals(Enclosure("https://e.org/m.mp4", 99, "video/mp4"), eps[1].enclosure)
        assertEquals("https://e.org/post", eps[2].stableId)
    }

    @Test
    fun truncatedDocumentKeepsWhatArrived() {
        val eps = parse(Fixtures.TRUNCATED).episodes
        assertEquals(listOf("Complete", "Partial"), eps.map { it.title })
        assertEquals("https://e.org/1.mp3", eps[0].enclosure?.url)
    }

    @Test
    fun doctypeCommentsAndProcessingInstructionsAreSkipped() {
        val f = parse(Fixtures.DOCTYPE)
        assertEquals("With Doctype", f.title)
        assertEquals("A", f.episodes.single().title)
    }

    @Test
    fun nonFeedsAreRejected() {
        assertFailsWith<FeedParseException> { parse(Fixtures.HTML_PAGE) }
        assertFailsWith<FeedParseException> { parse("") }
        assertFailsWith<FeedParseException> { parse("<rss version=\"2.0\"></rss>") }
    }

    @Test
    fun deepNestingDoesNotOverflow() {
        val deep = "<rss><channel><title>Deep</title><item><title>x</title><description>" +
            "<div>".repeat(10_000) + "</description></item></channel></rss>"
        assertEquals("x", parse(deep).episodes.single().title)
    }

    @Test
    fun fiveThousandItemsParseQuickly() {
        val xml = Fixtures.bigFeed(5_000)
        lateinit var f: Feed
        val t = measureTime { f = parse(xml) }
        assertEquals(5_000, f.episodes.size)
        assertEquals("<p>Notes for 4999 with some realistic text.</p>", f.episodes.last().contentHtml)
        assertTrue(t.inWholeSeconds < 5, "took $t")
    }
}
