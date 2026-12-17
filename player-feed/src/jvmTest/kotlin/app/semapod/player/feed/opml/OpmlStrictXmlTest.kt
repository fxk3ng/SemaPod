/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed.opml

import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals

/** The writer's output must satisfy a strict, independent XML parser (the JDK's), not just our lenient one. */
class OpmlStrictXmlTest {
    @Test
    fun writerOutputIsWellFormedAndAttributesSurvive() {
        val feeds = listOf(
            OpmlFeed("https://e.org/a.xml?x=1&y=\"2\"", "Quotes \"and\" <tags> & amps", "https://e.org/?a=1&b=2"),
            OpmlFeed("https://e.org/b.xml", "Line\nbreak\tand tab, 🎙 ü \u0001ctl"),
        )
        val xml = OpmlWriter.write("T & <t>", feeds, 0)
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val doc = factory.newDocumentBuilder().parse(xml.byteInputStream())
        assertEquals("T & <t>", doc.getElementsByTagName("title").item(0).textContent)
        val outlines = doc.getElementsByTagName("outline")
        assertEquals(2, outlines.length)
        val a = outlines.item(0) as Element
        assertEquals(feeds[0].xmlUrl, a.getAttribute("xmlUrl"))
        assertEquals(feeds[0].title, a.getAttribute("text"))
        assertEquals(feeds[0].htmlUrl, a.getAttribute("htmlUrl"))
        val b = outlines.item(1) as Element
        assertEquals("Line\nbreak\tand tab, 🎙 ü ctl", b.getAttribute("title")) // control char dropped
    }
}
