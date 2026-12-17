/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed

/**
 * Synthetic feed fixtures, each reproducing a quirk seen in real-world feeds. All text is invented, so these
 * are committed and run everywhere. The real-world feeds live outside git: see RealFeedsTest (jvmTest).
 */
@Suppress("MaxLineLength")
internal object Fixtures {
    /** 1. Clean RSS 2.0 with full iTunes + Podcasting 2.0 tags. */
    const val FULL_P20 = """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:podcast="https://podcastindex.org/namespace/1.0"
     xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:atom="http://www.w3.org/2005/Atom">
<channel>
  <title>Ridge Talk</title>
  <link>https://example.org/ridge</link>
  <atom:link href="https://feeds.example.org/ridge.xml" rel="self" type="application/rss+xml"/>
  <atom:link href="https://feeds.example.org/ridge.xml?page=2" rel="next"/>
  <description>Conversations above the treeline.</description>
  <language>en-us</language>
  <itunes:author>Anna Example</itunes:author>
  <itunes:owner><itunes:name>Ridge Media</itunes:name><itunes:email>feeds@example.org</itunes:email></itunes:owner>
  <itunes:image href="https://example.org/cover.jpg"/>
  <itunes:explicit>false</itunes:explicit>
  <itunes:type>serial</itunes:type>
  <itunes:category text="Sports"><itunes:category text="Wilderness"/></itunes:category>
  <itunes:new-feed-url>https://new.example.org/ridge.xml</itunes:new-feed-url>
  <podcast:guid>917393e3-1b1e-5cef-ace4-edaa54e1f810</podcast:guid>
  <podcast:locked owner="feeds@example.org">yes</podcast:locked>
  <podcast:medium>podcast</podcast:medium>
  <podcast:funding url="https://example.org/support">Support the show</podcast:funding>
  <atom:link rel="payment" href="https://example.org/tip" title="Leave a tip"/>
  <podcast:podroll>
    <podcast:remoteItem feedGuid="0b1c" feedUrl="https://feeds.example.org/valley.xml" title="Valley Voices"/>
    <podcast:remoteItem feedGuid="2d3e"/>
    <podcast:remoteItem feedGuid="4f5a" feedUrl="https://feeds.example.org/x.xml" itemGuid="one-episode"/>
  </podcast:podroll>
  <podcast:license url="https://creativecommons.org/licenses/by/4.0/">cc-by-4.0</podcast:license>
  <podcast:person role="host" img="https://example.org/anna.jpg">Anna Example</podcast:person>
  <item>
    <title>Ep. 12: Crossing the Col</title>
    <guid isPermaLink="false">ridge-012</guid>
    <pubDate>Tue, 02 Dec 2025 07:30:00 +0100</pubDate>
    <enclosure url="https://cdn.example.org/012.mp3" length="48211234" type="audio/mpeg"/>
    <itunes:duration>1:02:03</itunes:duration>
    <itunes:season>2</itunes:season>
    <itunes:episode>12</itunes:episode>
    <itunes:episodeType>full</itunes:episodeType>
    <itunes:image href="https://example.org/012.jpg"/>
    <itunes:subtitle>Wind, maps and a wrong turn.</itunes:subtitle>
    <description>Plain description.</description>
    <content:encoded><![CDATA[<p>Show notes with <a href="https://example.org">a link</a> & more.</p>]]></content:encoded>
    <podcast:transcript url="https://example.org/012.vtt" type="text/vtt" language="en-US"/>
    <podcast:transcript url="https://example.org/012.json" type="application/json" rel="captions"/>
    <podcast:chapters url="https://example.org/012-chapters.json" type="application/json+chapters"/>
    <podcast:person role="guest" href="https://example.org/ben">Ben Guest</podcast:person>
    <podcast:person>Anna Example</podcast:person>
    <podcast:soundbite startTime="73.0" duration="60.0">The wrong fork</podcast:soundbite>
    <podcast:socialInteract protocol="twitter" uri="https://old.example.org/1" priority="2"/>
    <podcast:socialInteract protocol="activitypub" uri="https://social.example.org/@anna/12" priority="1"/>
    <podcast:soundbite startTime="-5" duration="10">invalid, dropped</podcast:soundbite>
  </item>
  <item>
    <title>Trailer</title>
    <guid>ridge-trailer</guid>
    <pubDate>Wed, 5 Mar 2025 09:00 PST</pubDate>
    <enclosure url="https://cdn.example.org/trailer.mp3" type="audio/mpeg" length="0"/>
    <itunes:duration>95</itunes:duration>
    <itunes:episodeType>trailer</itunes:episodeType>
  </item>
</channel>
</rss>"""

    /** 2. Undeclared HTML entities, bare ampersands, a lone '<'. */
    const val HTML_ENTITIES = """<?xml version="1.0"?>
<rss version="2.0"><channel>
  <title>Q&A&nbsp;Hour &ndash; Caf&eacute; Edition</title>
  <description>Fish & Chips &amp; more; 3 < 5 &unknown; &#x1F399;</description>
  <item><title>Tom & Jerry&hellip;</title><enclosure url="https://e.org/a.mp3?x=1&y=2" type="audio/mpeg"/></item>
</channel></rss>"""

    /** 3. Namespace prefixes used without any xmlns declaration. */
    const val UNDECLARED_PREFIXES = """<rss version="2.0"><channel>
  <title>Sloppy</title>
  <itunes:author>Someone</itunes:author>
  <itunes:image href="https://e.org/c.png"/>
  <item><title>One</title><itunes:duration>12:30</itunes:duration><podcast:transcript url="https://e.org/t.srt" type="application/x-subrip"/>
  <enclosure url="https://e.org/1.m4a" type="audio/x-m4a"/></item>
</channel></rss>"""

    /** 7. Unescaped HTML inside description, plus an unclosed <p> and a stray end tag. */
    const val UNESCAPED_HTML = """<rss version="2.0"><channel><title>Raw HTML</title>
  <item><title>Notes</title><description><p>Intro<br>with <b>bold</b> and <a href="https://e.org">link</a></description>
  </span><enclosure url="https://e.org/2.mp3" type="audio/mpeg"/></item>
</channel></rss>"""

    /** 8. Atom feed with enclosure links and xml:lang on the root. */
    const val ATOM = """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xml:lang="de_de">
  <title>Atom Cast</title>
  <subtitle>Ein Podcast im Atom-Format</subtitle>
  <link href="https://example.de/"/>
  <link rel="self" href="https://example.de/atom.xml"/>
  <author><name>Felix Muster</name></author>
  <logo>https://example.de/logo.png</logo>
  <entry>
    <id>urn:uuid:1225c695-cfb8-4ebb-aaaa-80da344efa6a</id>
    <title>Folge 1</title>
    <published>2025-06-01T12:00:00+02:00</published>
    <link rel="alternate" href="https://example.de/1"/>
    <link rel="enclosure" type="audio/mpeg" length="1337" href="https://example.de/1.mp3"/>
    <summary>Kurz.</summary>
    <itunes:duration>3600</itunes:duration>
  </entry>
  <entry><title>Nur Text</title><id>x</id><updated>2025-11-30T00:00:00Z</updated></entry>
</feed>"""

    /** 9. RSS 1.0 (RDF): items are siblings of the channel. */
    const val RDF = """<?xml version="1.0"?>
<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/" xmlns:dc="http://purl.org/dc/elements/1.1/">
  <channel rdf:about="https://e.org/"><title>Old School</title><link>https://e.org/</link><description>RDF feed</description></channel>
  <item rdf:about="https://e.org/1"><title>First</title><link>https://e.org/1</link><dc:date>1999-01-01T10:00:00Z</dc:date></item>
</rdf:RDF>"""

    /** 10. No guids, image enclosure before the audio one, media:content fallback, an empty item. */
    const val ENCLOSURE_EDGE_CASES = """<rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/"><channel><title>Edges</title>
  <item><title>Two enclosures</title><enclosure url="https://e.org/art.jpg" type="image/jpeg"/><enclosure url="https://e.org/ep.mp3" type="audio/mpeg"/></item>
  <item><title>Media RSS only</title><media:content url="https://e.org/m.mp4" type="video/mp4" fileSize="99"/></item>
  <item><title>Link only</title><link>https://e.org/post</link></item>
  <item><description>no title, no media: dropped</description></item>
</channel></rss>"""

    /** 11. Truncated download: EOF in the middle of the second item. */
    const val TRUNCATED = """<rss version="2.0"><channel><title>Cut</title>
  <item><title>Complete</title><enclosure url="https://e.org/1.mp3" type="audio/mpeg"/></item>
  <item><title>Partial</title><enclosure url="https://e.org/2.mp3" ty"""

    /** 13. DOCTYPE with internal subset, comments, processing instructions. */
    const val DOCTYPE = """<?xml version="1.0"?>
<!DOCTYPE rss [ <!ENTITY brand "Ridge"> <!-- > inside subset --> ]>
<?xml-stylesheet type="text/xsl" href="style.xsl"?>
<!-- generated by SomeHost -->
<rss version="2.0"><channel><title>With Doctype</title><!-- note --><item><title>A</title><enclosure url="https://e.org/a.mp3" type="audio/mpeg"/></item></channel></rss>"""

    /** 14. Not a feed. */
    const val HTML_PAGE = """<!DOCTYPE html><html><head><title>Not found</title></head><body>404</body></html>"""

    fun bigFeed(items: Int): String = buildString {
        append("""<rss version="2.0"><channel><title>Big</title>""")
        repeat(items) {
            append("<item><title>Episode $it</title><guid>g$it</guid><pubDate>Tue, 02 Dec 2025 07:30:00 GMT</pubDate>")
            append("""<enclosure url="https://e.org/$it.mp3" length="123" type="audio/mpeg"/>""")
            append("<description>&lt;p&gt;Notes for $it with some realistic text.&lt;/p&gt;</description></item>")
        }
        append("</channel></rss>")
    }
}
