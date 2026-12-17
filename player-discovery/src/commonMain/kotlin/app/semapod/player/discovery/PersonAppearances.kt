/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

/**
 * S5-19: Podcast Index's `search/byperson` is a full-text search: "Stefan Kunze" also finds recruiting shows that
 * mention a Stefan and a Kunze. Only episodes naming the whole name (in the title, the notes or as the show's
 * author) count; they are grouped by show. Whoever is the show's author, or in [HOST_EPISODES] of its episodes,
 * hosts it.
 */
object PersonAppearances {
    const val HOST_EPISODES = 3

    fun of(name: String, episodes: List<IndexEpisode>): ShowAppearances {
        val wanted = fold(name)
        if (wanted.length < MIN_NAME) return ShowAppearances()
        val named = episodes.filter { e ->
            listOfNotNull(e.title, e.description, e.feedAuthor).any { wanted in fold(it) }
        }
        val shows = named.groupBy { it.feedUrl ?: it.feedTitle.orEmpty() }.mapNotNull { (_, eps) ->
            val first = eps.maxByOrNull { it.publishedEpochS ?: 0 } ?: return@mapNotNull null
            val title = eps.firstNotNullOfOrNull { it.feedTitle?.takeIf(String::isNotBlank) } ?: return@mapNotNull null
            val author = eps.any { e -> e.feedAuthor?.let { wanted in fold(it) } == true }
            ShowAppearance(
                feedTitle = title,
                feedUrl = first.feedUrl,
                imageUrl = first.feedImage ?: first.imageUrl,
                episodes = eps.size,
                hosts = author || eps.size >= HOST_EPISODES,
                latestTitle = first.title,
            )
        }
        return ShowAppearances(
            shows.sortedWith(
                compareByDescending<ShowAppearance> {
                    it.hosts
                }.thenByDescending { it.episodes },
            ),
        )
    }

    /** Lower case, common accents dropped, any run of non-letters one space. */
    internal fun fold(text: String): String = buildString {
        var space = true
        for (c in text.lowercase()) {
            val f = FOLD[c] ?: c.toString()
            if (f.all { it.isLetterOrDigit() }) {
                append(f)
                space = false
            } else if (!space) {
                append(' ')
                space = true
            }
        }
    }.trim()

    private const val MIN_NAME = 5
    private val FOLD: Map<Char, String> = buildMap {
        fun put(chars: String, to: String) = chars.forEach { put(it, to) }
        put("àáâãåāăą", "a")
        put("ä", "ae")
        put("çćč", "c")
        put("èéêëēėęě", "e")
        put("ìíîïī", "i")
        put("ñńň", "n")
        put("òóôõøō", "o")
        put("ö", "oe")
        put("ùúûūů", "u")
        put("ü", "ue")
        put("ýÿ", "y")
        put("śšş", "s")
        put("źżž", "z")
        put("ß", "ss")
        put("ł", "l")
        put("ř", "r")
        put("ť", "t")
        put("ď", "d")
    }
}
