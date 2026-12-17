/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("ReturnCount") // a hand-written scanner: early returns at each token boundary read clearest

package app.semapod.player.feed.xml

/**
 * Lenient XML pull tokenizer for podcast feeds (ADR-005). Never throws on malformed input:
 * - undeclared entities (`&nbsp;`, `&eacute;`) are resolved from an HTML table, unknown ones kept verbatim;
 * - a bare `&` or `<` that can't start markup is text;
 * - DOCTYPE (incl. internal subset), comments and processing instructions are skipped;
 * - unclosed constructs at EOF end the document.
 */
@Suppress("TooManyFunctions") // one small function per lexical construct
internal class XmlTokenizer(private val s: String) {
    private var pos = 0
    private var pushedBack: XmlEvent? = null

    fun pushBack(e: XmlEvent) {
        check(pushedBack == null) { "only one event of push-back" }
        pushedBack = e
    }

    fun next(): XmlEvent {
        pushedBack?.let {
            pushedBack = null
            return it
        }
        while (pos < s.length) {
            if (s[pos] != '<') return text()
            val e = markup()
            if (e != null) return e
        }
        return XmlEvent.Eof
    }

    /** Returns null for constructs that produce no event (comments, PIs, DOCTYPE). */
    private fun markup(): XmlEvent? = when {
        s.startsWith("<!--", pos) -> skipPast("-->").let { null }

        s.startsWith("<![CDATA[", pos) -> cdata()

        s.startsWith("<!", pos) -> skipDoctype().let { null }

        s.startsWith("<?", pos) -> skipPast("?>").let { null }

        s.startsWith("</", pos) -> endTag()

        pos + 1 < s.length && isNameStart(s[pos + 1]) -> startTag()

        else -> {
            pos++ // a lone '<' in text
            XmlEvent.Text("<")
        }
    }

    private fun text(): XmlEvent {
        val end = s.indexOf('<', pos).let { if (it < 0) s.length else it }
        val raw = s.substring(pos, end)
        pos = end
        return XmlEvent.Text(Entities.decode(raw))
    }

    private fun cdata(): XmlEvent {
        val start = pos + CDATA_OPEN
        val end = s.indexOf("]]>", start).let { if (it < 0) s.length else it }
        pos = minOf(s.length, end + CDATA_CLOSE)
        return XmlEvent.Text(s.substring(start, end))
    }

    private fun endTag(): XmlEvent {
        val close = s.indexOf('>', pos).let { if (it < 0) s.length else it }
        val name = s.substring(pos + 2, close).trim()
        pos = minOf(s.length, close + 1)
        return XmlEvent.End(name)
    }

    private fun startTag(): XmlEvent {
        pos++ // '<'
        val name = readName()
        val attrs = LinkedHashMap<String, String>()
        while (pos < s.length) {
            skipWhitespace()
            when {
                pos >= s.length -> break

                s[pos] == '>' -> {
                    pos++
                    return XmlEvent.Start(name, attrs, selfClosing = false)
                }

                s.startsWith("/>", pos) -> {
                    pos += 2
                    return XmlEvent.Start(name, attrs, selfClosing = true)
                }

                isNameChar(s[pos]) -> readAttribute(attrs)

                else -> pos++ // junk inside a tag: skip it
            }
        }
        return XmlEvent.Start(name, attrs, selfClosing = true)
    }

    private fun readAttribute(into: MutableMap<String, String>) {
        val name = readName()
        skipWhitespace()
        if (pos < s.length && s[pos] == '=') {
            pos++
            skipWhitespace()
            into[name] = Entities.decode(readAttributeValue())
        } else {
            into[name] = "" // HTML-style boolean attribute
        }
    }

    private fun readAttributeValue(): String {
        if (pos >= s.length) return ""
        val q = s[pos]
        if (q == '"' || q == '\'') {
            val end = s.indexOf(q, pos + 1).let { if (it < 0) s.length else it }
            val v = s.substring(pos + 1, end)
            pos = minOf(s.length, end + 1)
            return v
        }
        val start = pos
        while (pos < s.length && isUnquotedValueChar(s[pos]) && !s.startsWith("/>", pos)) pos++
        return s.substring(start, pos)
    }

    private fun readName(): String {
        val start = pos
        while (pos < s.length && isNameChar(s[pos])) pos++
        return s.substring(start, pos)
    }

    private fun skipWhitespace() {
        while (pos < s.length && s[pos].isWhitespace()) pos++
    }

    private fun skipPast(terminator: String) {
        val end = s.indexOf(terminator, pos)
        pos = if (end < 0) s.length else end + terminator.length
    }

    /** `<!DOCTYPE rss [ <!ENTITY ...> ]>`: the internal subset may contain '>' inside brackets. */
    private fun skipDoctype() {
        var depth = 0
        while (pos < s.length) {
            when (s[pos]) {
                '[' -> depth++

                ']' -> depth--

                '>' -> if (depth <= 0) {
                    pos++
                    return
                }
            }
            pos++
        }
    }

    private companion object {
        const val CDATA_OPEN = 9 // "<![CDATA[".length
        const val CDATA_CLOSE = 3

        fun isNameStart(c: Char) = c.isLetter() || c == '_' || c == ':'

        fun isNameChar(c: Char) = c.isLetterOrDigit() || c == '_' || c == ':' || c == '-' || c == '.'

        fun isUnquotedValueChar(c: Char) = !c.isWhitespace() && c != '>'
    }
}

internal sealed interface XmlEvent {
    data class Start(val name: String, val attrs: Map<String, String>, val selfClosing: Boolean) : XmlEvent

    data class End(val name: String) : XmlEvent

    data class Text(val text: String) : XmlEvent

    data object Eof : XmlEvent
}

/** Small element tree: built per channel child / per item, so a whole feed is never held as a DOM. */
internal class XmlElement(
    val prefix: String,
    val local: String,
    /** Namespace URI, or null when the prefix was never declared (common in sloppy feeds). */
    val uri: String?,
    val attrs: Map<String, String>,
    val children: List<XmlElement>,
    /** Direct text content (text + CDATA, in order), untrimmed. */
    val text: String,
    /** Mixed content as it appeared: text and child markup, for HTML that wasn't escaped. */
    val markup: String,
) {
    fun attr(name: String): String? =
        attrs[name] ?: attrs.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/**
 * Builds [XmlElement]s from a [XmlTokenizer], tracking namespace scopes and recovering from bad nesting:
 * an end tag for an ancestor closes the current element; stray end tags are ignored.
 */
internal class XmlTreeReader(private val tokens: XmlTokenizer) {
    /** Reads the subtree of [start], whose Start event was just consumed. */
    fun readElement(start: XmlEvent.Start, scope: NsScope, ancestors: List<String> = emptyList()): XmlElement {
        val ns = scope.child(start.attrs)
        val (prefix, local) = split(start.name)
        val c = if (start.selfClosing) Content() else readContent(ns, ancestors + start.name)
        return XmlElement(
            prefix,
            local,
            ns.resolve(prefix),
            start.attrs,
            c.children,
            c.text.toString(),
            c.markup.toString(),
        )
    }

    private class Content {
        val children = mutableListOf<XmlElement>()
        val text = StringBuilder()
        val markup = StringBuilder()
    }

    /** [path] ends with the element being read. */
    private fun readContent(ns: NsScope, path: List<String>): Content {
        val c = Content()
        var open = true
        while (open) {
            when (val e = tokens.next()) {
                is XmlEvent.Text -> {
                    c.text.append(e.text)
                    c.markup.append(e.text)
                }

                // Beyond MAX_DEPTH, start tags are dropped; their end tags are then stray and ignored.
                is XmlEvent.Start -> if (path.size < MAX_DEPTH) {
                    val child = readElement(e, ns, path)
                    c.children += child
                    c.markup.append(child.toMarkup())
                }

                is XmlEvent.End -> open = !closes(e, path)

                XmlEvent.Eof -> open = false
            }
        }
        return c
    }

    /**
     * True if [e] ends the element being read (last of [path]) or one of its ancestors. An ancestor's end tag
     * implicitly closes us and is pushed back for it; any other end tag is stray and ignored.
     */
    private fun closes(e: XmlEvent.End, path: List<String>): Boolean {
        val i = path.indexOfLast { it.equals(e.name, ignoreCase = true) }
        if (i in 0 until path.lastIndex) tokens.pushBack(e)
        return i >= 0
    }

    private companion object {
        const val MAX_DEPTH = 64

        fun split(name: String): Pair<String, String> {
            val i = name.indexOf(':')
            return if (i < 0) "" to name else name.substring(0, i) to name.substring(i + 1)
        }
    }
}

internal class NsScope(private val bindings: Map<String, String>) {
    fun child(attrs: Map<String, String>): NsScope {
        val decl = attrs.filterKeys { it == "xmlns" || it.startsWith("xmlns:") }
        if (decl.isEmpty()) return this
        return NsScope(bindings + decl.mapKeys { it.key.substringAfter("xmlns:", "") })
    }

    fun resolve(prefix: String): String? = bindings[prefix]

    companion object {
        val EMPTY = NsScope(emptyMap())
    }
}

/** Re-serialises an element for HTML that arrived unescaped inside <description>. */
internal fun XmlElement.toMarkup(): String {
    val name = if (prefix.isEmpty()) local else "$prefix:$local"
    val a = attrs.entries.joinToString("") { """ ${it.key}="${it.value.replace("\"", "&quot;")}"""" }
    return if (markup.isEmpty() && children.isEmpty()) "<$name$a/>" else "<$name$a>$markup</$name>"
}
