/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed.opml

import app.semapod.player.feed.FeedDates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fixtures model the *structure* of other apps' exports as observed in the wild (flat 2.0, nested under a
 * "feeds" folder, episodes nested in feed outlines, sloppy hand-edited files). Names and URLs are invented.
 * Real exports from Felix's apps are a follow-up (they're personal data, so they stay out of git).
 */
class OpmlTest {
    @Test
    fun flatOpml20() {
        val doc = OpmlParser.parse(
            """<?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0"><head><title>Subscriptions</title><dateCreated>Sat, 05 Dec 2026 10:00:00 GMT</dateCreated></head>
            <body>
              <outline text="Ridge Talk" title="Ridge Talk" type="rss" xmlUrl="https://feeds.example.org/ridge.xml" htmlUrl="https://example.org"/>
              <outline text="Second" type="rss" xmlUrl="https://e.org/2.rss"/>
            </body></opml>""",
        )
        assertEquals("Subscriptions", doc.title)
        assertEquals(
            listOf(
                OpmlFeed("https://feeds.example.org/ridge.xml", "Ridge Talk", "https://example.org"),
                OpmlFeed("https://e.org/2.rss", "Second"),
            ),
            doc.feeds,
        )
    }

    @Test
    fun opml10NestedUnderAFeedsFolder() {
        val doc = OpmlParser.parse(
            """<?xml version="1.0" encoding="utf-8" standalone="no"?>
            <opml version="1.0"><head><title>Feeds</title></head><body>
              <outline text="feeds">
                <outline type="rss" text="Ridge Talk" xmlUrl="https://feeds.example.org/ridge.xml" />
                <outline type="rss" text="Atom Cast" xmlUrl="https://example.de/atom.xml" />
              </outline>
            </body></opml>""",
        )
        assertEquals(listOf("feeds", "feeds"), doc.feeds.map { it.groups.single() })
        assertEquals(listOf("Ridge Talk", "Atom Cast"), doc.feeds.map { it.title })
    }

    @Test
    fun episodesAndPlaylistsInsideFeedOutlinesAreNotSubscriptions() {
        val doc = OpmlParser.parse(
            """<?xml version="1.0" encoding="utf-8"?>
            <opml version="1.0"><head><title>Podcast Subscriptions</title></head><body>
              <outline text="playlists"><outline type="podcast-playlist" text="All Episodes"/></outline>
              <outline text="feeds">
                <outline type="rss" text="Ridge Talk" title="Ridge Talk" xmlUrl="https://feeds.example.org/ridge.xml" htmlUrl="https://example.org" appId="123">
                  <outline type="podcast-episode" text="Ep. 12" url="https://example.org/12" enclosureUrl="https://cdn.example.org/12.mp3" played="1"/>
                  <outline type="podcast-episode" text="Ep. 11" url="https://example.org/11"/>
                </outline>
              </outline>
            </body></opml>""",
        )
        assertEquals(listOf("https://feeds.example.org/ridge.xml"), doc.feeds.map { it.xmlUrl })
    }

    @Test
    fun sloppyHandEditedFile() {
        val doc = OpmlParser.parse(
            """<opml version="2.0"><body>
              <outline text="News">
                <outline text="Caf&eacute; &amp; Talk&nbsp;Show" xmlurl="feed://example.org/cafe.xml"/>
                <outline title="Plain url attr" type="link" url="https://e.org/link.rss"/>
                <outline text="Dup" xmlUrl="https://example.org/cafe.xml"/>
                <outline text="Bad" xmlUrl="javascript:alert(1)"/>
                <outline text="Query & amp" xmlUrl="https://e.org/f?a=1&b=2"/>
                <outline text="itpc" xmlUrl="  itpc://e.org/apple.xml  "/>
              </outline>
              <outline text="Unclosed folder"><outline text="Inner" xmlUrl="https://e.org/inner.xml">
            </body>""",
        )
        assertNull(doc.title)
        assertEquals(
            listOf(
                "https://example.org/cafe.xml",
                "https://e.org/link.rss",
                "https://e.org/f?a=1&b=2",
                "https://e.org/apple.xml",
                "https://e.org/inner.xml",
            ),
            doc.feeds.map { it.xmlUrl },
        )
        assertEquals("Café & Talk Show", doc.feeds[0].title)
        assertEquals(listOf("News"), doc.feeds[0].groups)
        assertEquals(listOf("Unclosed folder"), doc.feeds.last().groups)
        assertTrue(doc.warnings.single().contains("Bad"))
    }

    @Test
    fun nonOpmlIsRejected() {
        assertFailsWith<OpmlParseException> { OpmlParser.parse("<html><body>nope</body></html>") }
        assertFailsWith<OpmlParseException> { OpmlParser.parse("") }
    }

    @Test
    fun roundTripKeepsEverythingThroughHostileTitles() {
        val feeds = listOf(
            OpmlFeed("https://e.org/a.xml?x=1&y=\"2\"", "Quotes \"and\" <tags> & ampersands", "https://e.org/?a=1&b=2"),
            OpmlFeed("https://e.org/b.xml", "Line\nbreak\tand tab, emoji 🎙, ümlaut"),
            OpmlFeed("https://e.org/c.xml", null),
        )
        val xml = OpmlWriter.write("SemaPod subscriptions", feeds, createdEpochMs = 1_764_657_000_000)
        val back = OpmlParser.parse(xml)
        assertEquals("SemaPod subscriptions", back.title)
        assertEquals(feeds[0], back.feeds[0])
        assertEquals(feeds[1], back.feeds[1])
        assertEquals(OpmlFeed("https://e.org/c.xml", "https://e.org/c.xml"), back.feeds[2]) // untitled: URL as text
        assertTrue("<dateCreated>Tue, 02 Dec 2025 06:30:00 GMT</dateCreated>" in xml)
    }

    @Test
    fun foldersRoundTripIncludingNesting() {
        val feeds = listOf(
            OpmlFeed("https://a.example.org/f", "A"),
            OpmlFeed("https://b.example.org/f", "B", groups = listOf("Walks")),
            OpmlFeed("https://c.example.org/f", "C", groups = listOf("Walks", "Alps & Dolomites")),
            OpmlFeed("https://d.example.org/f", "D", groups = listOf("News")),
            OpmlFeed("https://e.example.org/f", "E", groups = listOf("Walks")),
        )
        val back = OpmlParser.parse(OpmlWriter.write("t", feeds, createdEpochMs = 0)).feeds
        assertEquals(feeds.associate { it.xmlUrl to it.groups }, back.associate { it.xmlUrl to it.groups })
    }

    @Test
    fun controlCharactersAreDroppedFromOutput() {
        assertEquals("ab", OpmlWriter.escape("a\u0001\u001Fb"))
    }

    @Test
    fun rfc822FormatMatchesPython() {
        // Expected values from Python email.utils.formatdate(t, usegmt=True).
        val cases = mapOf(
            1_764_657_000L to "Tue, 02 Dec 2025 06:30:00 GMT",
            0L to "Thu, 01 Jan 1970 00:00:00 GMT",
            951_782_400L to "Tue, 29 Feb 2000 00:00:00 GMT",
            1_709_251_199L to "Thu, 29 Feb 2024 23:59:59 GMT",
            4_102_444_800L to "Fri, 01 Jan 2100 00:00:00 GMT",
            -86_400L to "Wed, 31 Dec 1969 00:00:00 GMT",
        )
        cases.forEach { (s, expected) -> assertEquals(expected, FeedDates.formatRfc822(s * 1000)) }
        cases.forEach { (s, text) -> assertEquals(s * 1000, FeedDates.parse(text)) } // and back
    }
}
