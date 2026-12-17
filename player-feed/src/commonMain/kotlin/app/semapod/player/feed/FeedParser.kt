/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed

import app.semapod.player.feed.xml.NsScope
import app.semapod.player.feed.xml.XmlElement
import app.semapod.player.feed.xml.XmlEvent
import app.semapod.player.feed.xml.XmlTokenizer
import app.semapod.player.feed.xml.XmlTreeReader

/**
 * RSS 2.0 / RSS 1.0 (RDF) / Atom → [Feed], with iTunes and Podcasting 2.0 tags (ADR-005).
 * Lenient: it recovers from broken XML, undeclared prefixes and bad encodings, and throws
 * [FeedParseException] only when the document isn't a feed at all.
 */
object FeedParser {
    fun parse(bytes: ByteArray): FeedParseResult {
        val decoded = FeedCharsets.decode(bytes)
        val result = parse(decoded.text)
        return result.copy(encoding = decoded.encoding, warnings = listOfNotNull(decoded.warning) + result.warnings)
    }

    fun parse(text: String): FeedParseResult {
        val tokens = XmlTokenizer(text)
        val root = firstStart(tokens) ?: throw FeedParseException("empty document")
        val reader = RootReader(tokens, root)
        when (root.name.substringAfter(':').lowercase()) {
            "rss" -> reader.rss()
            "rdf" -> reader.rdf()
            "feed" -> reader.atom()
            else -> throw FeedParseException("not a feed: root <${root.name}>")
        }
        val parts = reader.parts
        val feed = if (reader.isAtom) {
            AtomMapper.feed(parts.metadata, parts.episodes, root.attrs["xml:lang"])
        } else {
            RssMapper.channel(parts.metadata, parts.episodes)
        }
        if (feed.episodes.isEmpty()) parts.warnings += "feed has no episodes"
        return FeedParseResult(feed, "utf-8", parts.warnings)
    }

    /** Streams the root's children; only one item/entry subtree is in memory at a time. */
    private class RootReader(private val tokens: XmlTokenizer, private val root: XmlEvent.Start) {
        val parts = FeedParts()
        var isAtom = false
            private set
        private val tree = XmlTreeReader(tokens)
        private val scope = NsScope.EMPTY.child(root.attrs)
        private val rootPath = listOf(root.name)

        fun rss() {
            var sawChannel = false
            streamChildren(root, emptyList()) { child ->
                if (child.name.substringAfter(':').equals("channel", ignoreCase = true)) {
                    sawChannel = true
                    val chScope = scope.child(child.attrs)
                    streamChildren(child, rootPath) { s ->
                        parts.add(tree.readElement(s, chScope, rootPath + child.name), "item")
                    }
                } else {
                    tree.readElement(child, scope, rootPath) // foreign element at rss level: ignore
                }
            }
            if (!sawChannel) throw FeedParseException("<rss> without <channel>")
        }

        /** RSS 1.0: items are siblings of <channel>. */
        fun rdf() = streamChildren(root, emptyList()) { child ->
            val el = tree.readElement(child, scope, rootPath)
            if (el.isCore("channel")) parts.metadata += el.children else parts.add(el, "item")
        }

        fun atom() {
            isAtom = true
            streamChildren(root, emptyList()) { child -> parts.add(tree.readElement(child, scope, rootPath), "entry") }
        }

        /** Calls [onChild] for each child start tag of [parent] until its end tag (or an ancestor's). */
        private inline fun streamChildren(
            parent: XmlEvent.Start,
            ancestors: List<String>,
            onChild: (XmlEvent.Start) -> Unit,
        ) {
            var open = !parent.selfClosing
            while (open) {
                when (val e = tokens.next()) {
                    is XmlEvent.Start -> if (!e.selfClosing || e.attrs.isNotEmpty()) onChild(e)
                    is XmlEvent.End -> open = !closesParent(e, parent, ancestors)
                    is XmlEvent.Text -> Unit
                    XmlEvent.Eof -> open = false
                }
            }
        }

        /** True if [e] ends [parent], or an ancestor (then it is pushed back so the ancestor sees it too). */
        private fun closesParent(e: XmlEvent.End, parent: XmlEvent.Start, ancestors: List<String>): Boolean {
            if (e.name.equals(parent.name, ignoreCase = true)) return true
            val ancestor = ancestors.any { it.equals(e.name, ignoreCase = true) }
            if (ancestor) tokens.pushBack(e)
            return ancestor
        }
    }

    /** Channel-level elements are kept; each item/entry is mapped right away and its tree dropped. */
    private class FeedParts {
        val metadata = mutableListOf<XmlElement>()
        val episodes = mutableListOf<FeedEpisode>()
        val warnings = mutableListOf<String>()

        fun add(el: XmlElement, itemName: String) {
            when {
                !el.local.equals(itemName, ignoreCase = true) || el.prefix.isNotEmpty() -> metadata += el

                itemName == "entry" -> AtomMapper.entry(el)?.let { episodes += it }
                    ?: run { warnings += "entry without title or media" }

                else -> RssMapper.item(el)?.let { episodes += it } ?: run { warnings += "item without title or media" }
            }
        }
    }

    private fun firstStart(tokens: XmlTokenizer): XmlEvent.Start? {
        while (true) {
            when (val e = tokens.next()) {
                is XmlEvent.Start -> return e
                XmlEvent.Eof -> return null
                else -> Unit
            }
        }
    }
}

/** Namespace families: matched by URI, or by conventional prefix when a feed forgot to declare it. */
internal enum class Ns(val uris: Set<String>, val prefixes: Set<String>) {
    ITUNES(setOf("http://www.itunes.com/dtds/podcast-1.0.dtd"), setOf("itunes")),
    PODCAST(
        setOf(
            "https://podcastindex.org/namespace/1.0",
            "https://github.com/podcastindex-org/podcast-namespace/blob/main/docs/1.0.md",
        ),
        setOf("podcast"),
    ),
    CONTENT(setOf("http://purl.org/rss/1.0/modules/content/"), setOf("content")),
    ATOM(setOf("http://www.w3.org/2005/Atom"), setOf("atom", "atom10")),
    MEDIA(setOf("http://search.yahoo.com/mrss/"), setOf("media")),
    GOOGLEPLAY(setOf("http://www.google.com/schemas/play-podcasts/1.0"), setOf("googleplay")),
    DC(setOf("http://purl.org/dc/elements/1.1/"), setOf("dc")),
    PSC(setOf("http://podlove.org/simple-chapters"), setOf("psc")),
}

internal fun XmlElement.isNs(ns: Ns, name: String): Boolean {
    if (!local.equals(name, ignoreCase = true)) return false
    val u = uri?.lowercase()?.trimEnd('/')
    return (u != null && ns.uris.any { it.lowercase().trimEnd('/') == u }) || prefix.lowercase() in ns.prefixes
}

/** Un-namespaced RSS element (or RSS 1.0 default namespace). */
internal fun XmlElement.isCore(name: String): Boolean = prefix.isEmpty() && local.equals(name, ignoreCase = true)

internal fun XmlElement.child(ns: Ns, name: String) = children.firstOrNull { it.isNs(ns, name) }

internal fun XmlElement.coreChild(name: String) = children.firstOrNull { it.isCore(name) }

/** Trimmed text, or null when blank. */
internal fun XmlElement?.textOrNull(): String? = this?.text?.trim()?.takeIf { it.isNotEmpty() }

/** HTML content: the decoded text, or re-serialised markup if the publisher didn't escape it. */
internal fun XmlElement?.htmlOrNull(): String? {
    if (this == null) return null
    val s = if (children.isEmpty()) text else markup
    return s.trim().takeIf { it.isNotEmpty() }
}

internal fun yesNo(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
    "yes", "true", "explicit", "1" -> true
    "no", "false", "clean", "0" -> false
    else -> null
}

internal fun XmlElement.persons(): List<Person> = children.filter {
    it.isNs(Ns.PODCAST, "person")
}.mapNotNull { it.toPerson() }

/** podcast:person; role/group default to "host"/"cast" per the namespace spec. */
internal fun XmlElement.toPerson(): Person? = textOrNull()?.let {
    Person(it, attr("role")?.lowercase() ?: "host", attr("group")?.lowercase() ?: "cast", attr("img"), attr("href"))
}
