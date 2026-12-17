/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed

import app.semapod.player.feed.xml.XmlElement

/** Lookups over a flat list of channel-level elements. */
private class Elements(val all: List<XmlElement>) {
    fun core(name: String) = all.firstOrNull { it.isCore(name) }

    fun ns(ns: Ns, name: String) = all.firstOrNull { it.isNs(ns, name) }

    fun allNs(ns: Ns, name: String) = all.filter { it.isNs(ns, name) }

    fun atomLink(rel: String): String? =
        all.firstOrNull { it.isNs(Ns.ATOM, "link") && it.attr("rel").equals(rel, ignoreCase = true) }?.attr("href")
}

internal object RssMapper {
    fun channel(metadata: List<XmlElement>, episodes: List<FeedEpisode>): Feed {
        val c = Elements(metadata)
        val locked = c.ns(Ns.PODCAST, "locked")
        return Feed(
            title = c.core("title").textOrNull() ?: c.ns(Ns.ITUNES, "title").textOrNull(),
            link = c.core("link").textOrNull() ?: c.atomLink("alternate"),
            description = c.core("description").htmlOrNull()
                ?: c.ns(Ns.ITUNES, "summary").textOrNull()
                ?: c.ns(Ns.ITUNES, "subtitle").textOrNull(),
            language = c.core("language").textOrNull()?.let(::normaliseLanguage),
            author = c.ns(Ns.ITUNES, "author").textOrNull()
                ?: c.ns(Ns.GOOGLEPLAY, "author").textOrNull()
                ?: c.core("managingEditor").textOrNull(),
            ownerName = c.ns(Ns.ITUNES, "owner")?.child(Ns.ITUNES, "name").textOrNull(),
            imageUrl = c.ns(Ns.ITUNES, "image")?.attr("href")?.trim()
                ?: c.core("image")?.coreChild("url").textOrNull()
                ?: c.ns(Ns.GOOGLEPLAY, "image")?.attr("href"),
            explicit = yesNo(c.ns(Ns.ITUNES, "explicit").textOrNull()),
            type = c.ns(Ns.ITUNES, "type").textOrNull()?.lowercase(),
            complete = yesNo(c.ns(Ns.ITUNES, "complete").textOrNull()) == true,
            categories = categories(c),
            newFeedUrl = c.ns(Ns.ITUNES, "new-feed-url").textOrNull(),
            selfUrl = c.atomLink("self"),
            nextPageUrl = c.atomLink("next"),
            podcastGuid = c.ns(Ns.PODCAST, "guid").textOrNull(),
            locked = yesNo(locked.textOrNull()),
            medium = c.ns(Ns.PODCAST, "medium").textOrNull()?.lowercase(),
            funding = funding(c),
            persons = c.allNs(Ns.PODCAST, "person").mapNotNull { it.toPerson() },
            episodes = episodes,
            podroll = podroll(c),
            license = c.ns(Ns.PODCAST, "license")?.let { l ->
                l.textOrNull()?.let { License(it, l.attr("url")?.trim()) }
            },
        )
    }

    /** `podcast:funding`, then Podlove's `<atom:link rel="payment" href=… title=…/>`. */
    private fun funding(c: Elements): List<Funding> = c.allNs(Ns.PODCAST, "funding").mapNotNull { f ->
        f.attr("url")?.trim()?.let { Funding(it, f.textOrNull()) }
    } + c.allNs(Ns.ATOM, "link").filter { it.attr("rel").equals("payment", ignoreCase = true) }.mapNotNull { l ->
        l.attr("href")?.trim()?.let { Funding(it, l.attr("title")) }
    }

    /** Podcasts only: a podroll may also name single episodes (itemGuid). */
    private fun podroll(c: Elements): List<RemotePodcast> = c.ns(Ns.PODCAST, "podroll")?.children.orEmpty()
        .filter { it.isNs(Ns.PODCAST, "remoteItem") && it.attr("itemGuid") == null }
        .map { RemotePodcast(it.attr("feedUrl")?.trim(), it.attr("feedGuid")?.trim(), it.attr("title")?.trim()) }

    private fun categories(c: Elements): List<String> {
        val itunes = c.allNs(Ns.ITUNES, "category").flatMap { top ->
            listOfNotNull(top.attr("text")) +
                top.children.filter { it.isNs(Ns.ITUNES, "category") }.mapNotNull { it.attr("text") }
        }
        return (itunes + c.all.filter { it.isCore("category") }.mapNotNull { it.textOrNull() })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /** Null for items with neither a title nor any media: nothing a player could show. */
    fun item(el: XmlElement): FeedEpisode? {
        val enclosure = enclosure(el)
        val title = el.coreChild("title").textOrNull() ?: el.child(Ns.ITUNES, "title").textOrNull()
        if (title == null && enclosure == null) return null
        val description = el.coreChild("description").htmlOrNull()
        return FeedEpisode(
            guid = el.coreChild("guid").textOrNull(),
            title = title,
            summary = el.child(Ns.ITUNES, "subtitle").textOrNull()
                ?: el.child(Ns.ITUNES, "summary").textOrNull()
                ?: description,
            contentHtml = el.child(Ns.CONTENT, "encoded").htmlOrNull() ?: description,
            link = el.coreChild("link").textOrNull(),
            pubDateEpochMs = FeedDates.parse(
                el.coreChild("pubDate").textOrNull() ?: el.child(Ns.DC, "date").textOrNull(),
            ),
            enclosure = enclosure,
            durationSeconds = FeedDurations.parseSeconds(el.child(Ns.ITUNES, "duration").textOrNull()),
            season = el.child(Ns.ITUNES, "season").textOrNull()?.toIntOrNull()
                ?: el.child(Ns.PODCAST, "season").textOrNull()?.toIntOrNull(),
            episode = el.child(Ns.ITUNES, "episode").textOrNull()?.toIntOrNull()
                ?: el.child(Ns.PODCAST, "episode").textOrNull()?.toDoubleOrNull()?.toInt(),
            episodeType = el.child(Ns.ITUNES, "episodeType").textOrNull()?.lowercase(),
            explicit = yesNo(el.child(Ns.ITUNES, "explicit").textOrNull()),
            imageUrl = el.child(Ns.ITUNES, "image")?.attr("href")?.trim(),
            transcripts = transcripts(el),
            chapters = el.child(Ns.PODCAST, "chapters")?.let { c ->
                c.attr("url")?.trim()?.let { ChaptersRef(it, c.attr("type")) }
            },
            persons = el.persons(),
            soundbites = soundbites(el),
            inlineChapters = pscChapters(el),
            commentsUrl = comments(el),
        )
    }

    /** The publisher's first choice; protocol "disabled" says there are none. */
    private fun comments(el: XmlElement): String? =
        el.children.filter { it.isNs(Ns.PODCAST, "socialInteract") && it.attr("protocol") != "disabled" }
            .minByOrNull { it.attr("priority")?.toIntOrNull() ?: 0 }
            ?.attr("uri")?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    /** Podlove Simple Chapters 1.2: `<psc:chapters><psc:chapter start="00:01:02.500" title=… href=… image=…/>`. */
    private fun pscChapters(el: XmlElement): List<InlineChapter> {
        val container = el.child(Ns.PSC, "chapters") ?: return emptyList()
        return container.children.filter { it.isNs(Ns.PSC, "chapter") }.mapNotNull { c ->
            val start = FeedDurations.parseMillis(c.attr("start"))
            val title = c.attr("title")?.trim()?.takeIf { it.isNotEmpty() }
            if (start == null || title == null) {
                null
            } else {
                InlineChapter(start, title, c.attr("href")?.trim(), c.attr("image")?.trim())
            }
        }.sortedBy { it.startMs }
    }

    private fun transcripts(el: XmlElement) = el.children.filter { it.isNs(Ns.PODCAST, "transcript") }.mapNotNull { t ->
        t.attr("url")?.trim()?.let {
            Transcript(it, t.attr("type"), t.attr("language")?.let(::normaliseLanguage), t.attr("rel"))
        }
    }

    /** Drops soundbites with a negative start or a non-positive duration. */
    private fun soundbites(el: XmlElement) = el.children.filter { it.isNs(Ns.PODCAST, "soundbite") }.mapNotNull { s ->
        val start = s.attr("startTime")?.toDoubleOrNull()?.takeIf { it >= 0 }
        val dur = s.attr("duration")?.toDoubleOrNull()?.takeIf { it > 0 }
        if (start != null && dur != null) Soundbite(start, dur, s.textOrNull()) else null
    }

    /** First audio/video enclosure; falls back to the first enclosure of any type, then media:content. */
    private fun enclosure(el: XmlElement): Enclosure? {
        val all = el.children.filter { it.isCore("enclosure") }.mapNotNull { e ->
            e.attr("url")?.trim()?.takeIf { it.isNotEmpty() }?.let {
                Enclosure(it, e.attr("length")?.trim()?.toLongOrNull()?.takeIf { l -> l > 0 }, e.attr("type")?.trim())
            }
        }
        return all.firstOrNull { it.mimeType?.startsWith("audio") == true || it.mimeType?.startsWith("video") == true }
            ?: all.firstOrNull()
            ?: el.child(Ns.MEDIA, "content")?.let { m ->
                m.attr("url")?.trim()?.let { Enclosure(it, m.attr("fileSize")?.toLongOrNull(), m.attr("type")) }
            }
    }
}

internal object AtomMapper {
    fun feed(metadata: List<XmlElement>, episodes: List<FeedEpisode>, rootLang: String?): Feed {
        val c = Elements(metadata)
        fun atom(name: String) = metadata.firstOrNull {
            it.local.equals(name, ignoreCase = true) &&
                !it.isNs(Ns.ITUNES, name)
        }
        fun link(rel: String) = metadata.firstOrNull {
            it.local.equals("link", ignoreCase = true) && (it.attr("rel") ?: "alternate").equals(rel, ignoreCase = true)
        }?.attr("href")
        return Feed(
            title = atom("title").textOrNull(),
            link = link("alternate"),
            description = atom("subtitle").textOrNull() ?: c.ns(Ns.ITUNES, "summary").textOrNull(),
            language = rootLang?.let(::normaliseLanguage),
            author = atom("author")?.children?.firstOrNull { it.local.equals("name", ignoreCase = true) }.textOrNull()
                ?: c.ns(Ns.ITUNES, "author").textOrNull(),
            ownerName = null,
            imageUrl = c.ns(Ns.ITUNES, "image")?.attr("href") ?: atom("logo").textOrNull() ?: atom("icon").textOrNull(),
            explicit = yesNo(c.ns(Ns.ITUNES, "explicit").textOrNull()),
            type = null,
            complete = false,
            categories = metadata.filter { it.local.equals("category", ignoreCase = true) }.mapNotNull {
                it.attr("term")
                    ?: it.attr("text")
            },
            newFeedUrl = null,
            selfUrl = link("self"),
            nextPageUrl = link("next"),
            podcastGuid = c.ns(Ns.PODCAST, "guid").textOrNull(),
            locked = null,
            medium = null,
            funding = emptyList(),
            persons = emptyList(),
            episodes = episodes,
        )
    }

    fun entry(el: XmlElement): FeedEpisode? {
        fun atom(name: String) = el.children.firstOrNull {
            it.local.equals(name, ignoreCase = true) &&
                it.prefix.isEmpty()
        }
        val links = el.children.filter { it.local.equals("link", ignoreCase = true) && it.prefix.isEmpty() }
        val enc = links.firstOrNull { it.attr("rel").equals("enclosure", ignoreCase = true) }?.let { l ->
            l.attr("href")?.trim()?.let { Enclosure(it, l.attr("length")?.toLongOrNull(), l.attr("type")) }
        }
        val title = atom("title").textOrNull()
        if (title == null && enc == null) return null
        val content = atom("content").htmlOrNull()
        return FeedEpisode(
            guid = atom("id").textOrNull(),
            title = title,
            summary = atom("summary").textOrNull() ?: el.child(Ns.ITUNES, "subtitle").textOrNull(),
            contentHtml = content ?: atom("summary").htmlOrNull(),
            link = links.firstOrNull {
                (it.attr("rel") ?: "alternate").equals("alternate", ignoreCase = true)
            }?.attr("href"),
            pubDateEpochMs = FeedDates.parse(atom("published").textOrNull() ?: atom("updated").textOrNull()),
            enclosure = enc,
            durationSeconds = FeedDurations.parseSeconds(el.child(Ns.ITUNES, "duration").textOrNull()),
            season = el.child(Ns.ITUNES, "season").textOrNull()?.toIntOrNull(),
            episode = el.child(Ns.ITUNES, "episode").textOrNull()?.toIntOrNull(),
            episodeType = el.child(Ns.ITUNES, "episodeType").textOrNull()?.lowercase(),
            explicit = yesNo(el.child(Ns.ITUNES, "explicit").textOrNull()),
            imageUrl = el.child(Ns.ITUNES, "image")?.attr("href"),
            transcripts = emptyList(),
            chapters = null,
            persons = el.persons(),
            soundbites = emptyList(),
        )
    }
}

/** "de-de" → "de-DE", "EN_us" → "en-US". */
internal fun normaliseLanguage(raw: String): String? {
    val parts = raw.trim().replace('_', '-').split('-').filter { it.isNotEmpty() }
    if (parts.isEmpty()) return null
    return parts.mapIndexed { i, p ->
        when {
            i == 0 -> p.lowercase()
            p.length == 2 -> p.uppercase()
            else -> p
        }
    }.joinToString("-")
}
