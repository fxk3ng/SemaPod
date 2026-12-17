/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed.opml

import app.semapod.player.feed.FeedCharsets
import app.semapod.player.feed.FeedDates
import app.semapod.player.feed.xml.NsScope
import app.semapod.player.feed.xml.XmlElement
import app.semapod.player.feed.xml.XmlEvent
import app.semapod.player.feed.xml.XmlTokenizer
import app.semapod.player.feed.xml.XmlTreeReader

/** One subscription in an OPML file. */
data class OpmlFeed(
    val xmlUrl: String,
    val title: String?,
    val htmlUrl: String? = null,
    /** Titles of the enclosing non-feed outlines, outermost first (folders/categories in other apps). */
    val groups: List<String> = emptyList(),
)

data class OpmlDocument(val title: String?, val feeds: List<OpmlFeed>, val warnings: List<String>)

class OpmlParseException(message: String) : Exception(message)

/**
 * OPML 1.0/2.0 subscription lists, tolerant of what other podcast apps export (PLAN S1-04): feeds nested in
 * folders, episode outlines inside feed outlines, `xmlurl` in any case, `url` instead of `xmlUrl`,
 * `feed://` / `itpc://` / `pcast://` schemes, duplicates, and broken XML (same lenient tokenizer as feeds).
 */
object OpmlParser {
    /** Outline types that are never subscriptions (Overcast nests episodes and playlists). */
    private val NON_FEED_TYPES = setOf("podcast-episode", "playlist", "episode")

    fun parse(bytes: ByteArray): OpmlDocument = parse(FeedCharsets.decode(bytes).text)

    fun parse(text: String): OpmlDocument {
        val tokens = XmlTokenizer(text)
        val root = generateSequence { tokens.next() }
            .takeWhile { it != XmlEvent.Eof }
            .filterIsInstance<XmlEvent.Start>()
            .firstOrNull() ?: throw OpmlParseException("empty document")
        if (!root.name.equals("opml", ignoreCase = true)) throw OpmlParseException("not OPML: root <${root.name}>")
        val opml = XmlTreeReader(tokens).readElement(root, NsScope.EMPTY)
        val head = opml.children.firstOrNull { it.local.equals("head", ignoreCase = true) }
        val body = opml.children.firstOrNull { it.local.equals("body", ignoreCase = true) } ?: opml
        val warnings = mutableListOf<String>()
        val feeds = LinkedHashMap<String, OpmlFeed>() // first occurrence wins, order preserved
        collect(body, emptyList(), feeds, warnings)
        val title = head?.children?.firstOrNull { it.local.equals("title", ignoreCase = true) }?.text?.trim()
        return OpmlDocument(title?.takeIf { it.isNotEmpty() }, feeds.values.toList(), warnings)
    }

    private fun collect(
        parent: XmlElement,
        groups: List<String>,
        out: MutableMap<String, OpmlFeed>,
        warnings: MutableList<String>,
    ) {
        for (o in parent.children.filter { it.local.equals("outline", ignoreCase = true) }) {
            val type = o.attr("type")?.trim()?.lowercase()
            val label = (o.attr("title") ?: o.attr("text"))?.trim()?.takeIf { it.isNotEmpty() }
            val rawUrl = o.attr("xmlUrl") ?: o.attr("url")?.takeIf { type == "rss" || type == "link" || type == null }
            when {
                type in NON_FEED_TYPES -> Unit

                rawUrl.isNullOrBlank() -> collect(o, groups + listOfNotNull(label), out, warnings)

                // a folder
                else -> {
                    val url = normaliseFeedUrl(rawUrl)
                    if (url == null) {
                        warnings += "skipped '${label ?: rawUrl}': unsupported URL"
                    } else if (url !in out) {
                        out[url] = OpmlFeed(url, label, o.attr("htmlUrl")?.trim()?.takeIf { it.isNotEmpty() }, groups)
                    }
                    // Children of a feed outline are episodes (Overcast) or noise: never subscriptions.
                }
            }
        }
    }

    /**
     * `feed://`, `itpc://`, `pcast://`, `feed:https://` → https; null unless the result is http(s). Also used for
     * URLs users type or paste when subscribing.
     */
    fun normaliseFeedUrl(raw: String): String? {
        var u = raw.trim()
        val lower = u.lowercase()
        u = when {
            lower.startsWith("feed:http") -> u.substring("feed:".length)
            PODCAST_SCHEMES.any { lower.startsWith("$it://") } -> "https://" + u.substringAfter("://")
            else -> u
        }
        val scheme = u.substringBefore("://", "").lowercase()
        val host = u.substringAfter("://", "").substringBefore('/')
        val wellFormed = host.isNotBlank() && ' ' !in u
        return u.takeIf { scheme in WEB_SCHEMES && wellFormed }
    }

    private val PODCAST_SCHEMES = listOf("feed", "itpc", "pcast", "podcast")
    private val WEB_SCHEMES = setOf("http", "https")
}

/** Writes OPML 2.0. Output is strict, well-formed XML regardless of what the titles contain. */
object OpmlWriter {
    fun write(title: String, feeds: List<OpmlFeed>, createdEpochMs: Long): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<opml version="2.0">""").append('\n')
        append("  <head>\n")
        append("    <title>").append(escape(title)).append("</title>\n")
        append("    <dateCreated>").append(FeedDates.formatRfc822(createdEpochMs)).append("</dateCreated>\n")
        append("  </head>\n")
        append("  <body>\n")
        writeFolder(Folder.of(feeds), depth = 2)
        append("  </body>\n")
        append("</opml>\n")
    }

    /** Feeds grouped back into nested folder outlines, so other apps' folders survive a round trip. */
    private class Folder {
        val folders = LinkedHashMap<String, Folder>()
        val feeds = mutableListOf<OpmlFeed>()

        companion object {
            fun of(feeds: List<OpmlFeed>) = Folder().also { root ->
                for (f in feeds) f.groups.fold(root) { dir, name -> dir.folders.getOrPut(name) { Folder() } }.feeds += f
            }
        }
    }

    private fun StringBuilder.writeFolder(folder: Folder, depth: Int) {
        val indent = "  ".repeat(depth)
        for (f in folder.feeds) {
            val name = escape(f.title ?: f.xmlUrl)
            append(indent).append("""<outline type="rss" text="$name" title="$name" xmlUrl="${escape(f.xmlUrl)}"""")
            f.htmlUrl?.let { append(""" htmlUrl="${escape(it)}"""") }
            append("/>\n")
        }
        for ((name, sub) in folder.folders) {
            val label = escape(name)
            append(indent).append("""<outline text="$label" title="$label">""").append('\n')
            writeFolder(sub, depth + 1)
            append(indent).append("</outline>\n")
        }
    }

    /** Escapes for text and double-quoted attributes; drops characters XML 1.0 forbids. */
    internal fun escape(s: String): String = buildString(s.length) {
        for (c in s) {
            when {
                c == '&' -> append("&amp;")

                c == '<' -> append("&lt;")

                c == '>' -> append("&gt;")

                c == '"' -> append("&quot;")

                c == '\n' || c == '\t' -> append("&#").append(c.code).append(';')

                // keep them through attribute normalisation
                c == '\r' -> append("&#13;")

                c < ' ' || c == '￾' || c == '￿' -> Unit

                else -> append(c)
            }
        }
    }
}
