/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

/** Where a title can carry a guest's name. */
enum class TitleSlot {
    /** "Dana Amos: How rivers think", "Dana Amos über Flüsse", or the title is the name: "#12 - Dana Amos". */
    LEAD,

    /** "How rivers think – Dana Amos", "How rivers think | Dana Amos & Tom Reed". */
    END,

    /** "How rivers think (Dana Amos)". */
    PARENS,

    /** "How rivers think with Dana Amos", "The River Show meets Dana Amos" (S5-58). */
    WITH,

    /** "How do rivers think, Dana Amos?" (S5-58). */
    ADDRESSED,
}

/**
 * S5-53: an interview show puts its guest's name in the same place of every title. One title that starts with a name
 * says little ("Elon Musk: …" may be about him); a show whose titles mostly carry a different name in that place
 * says that this is where its guests are. A name that keeps coming back there is a host or a series, not a habit.
 */
object TitleHabit {
    private const val MIN_TITLES = 6
    private const val SHARE = 0.5
    private const val DISTINCT = 0.75

    /** The places where the show's [titles] usually name somebody new. */
    fun slots(titles: List<String>): Set<TitleSlot> {
        if (titles.size < MIN_TITLES) return emptySet()
        return TitleSlot.entries.filter { slot ->
            val named = titles.map { names(it, slot) }.filter { it.isNotEmpty() }
            val firsts = named.map { PersonNames.key(it.first()) }
            named.size >= titles.size * SHARE && firsts.distinct().size >= firsts.size * DISTINCT
        }.toSet()
    }

    /** The names [title] carries in [slots]. */
    fun names(title: String, slots: Set<TitleSlot>): List<String> =
        slots.flatMap { names(title, it) }.distinctBy(PersonNames::key)

    private fun names(title: String, slot: TitleSlot): List<String> = when (slot) {
        TitleSlot.WITH -> PeopleCandidates.namesAfter(title, MEETS) { true }
        TitleSlot.ADDRESSED -> listOfNotNull(PeopleCandidates.addressed(title))
        else -> inPlace(title, slot)
    }

    private fun inPlace(title: String, slot: TitleSlot): List<String> {
        val t = title.replace(PeopleCandidates.NUMBERING, "").replace(TRAILING_NUMBER, "").replace(YEAR, "").trim()
        val part = when (slot) {
            TitleSlot.LEAD -> LEAD.find(t)?.groupValues?.get(1)
            TitleSlot.END -> END.find(t)?.groupValues?.get(1)
            else -> PARENS.findAll(t).lastOrNull()?.groupValues?.get(1)
        }
        val names = part.orEmpty().split(JOINED).map { it.trim().trim('"', '„', '“', '”', '»', '«', '!', '?') }
            .mapNotNull(PersonNames::clean)
        return names
    }

    private val TRAILING_NUMBER = Regex("""\s*[(\[|–-]?\s*(?:#|Nr\.?\s*|Folge\s+|Ep\.?\s*)\d+\s*[)\]]?\s*$""")

    /** "Dana Amos (2026) – …": her second time on the show. */
    private val YEAR = Regex("""\s*\((?:19|20)\d{2}\)""")
    private val MEETS = Regex("""(?:^|[\s(])(?:mit|with|meets|trifft)(?=\s)""", RegexOption.IGNORE_CASE)
    private val LEAD =
        Regex("""^([^:–—|]{4,80}?)\s*(?:$|:|\s[–—|-]\s|,\s|\s(?:über|on|about|sur|sobre|su|over|om|o)\s)""")
    private val END = Regex("""(?:[:|]\s*|\s[–—-]\s+)([^:–—|()]{4,80})$""")
    private val PARENS = Regex("""\(([^()]{4,80})\)""")
    private val JOINED = Regex("""\s*(?:,|&|\+|/|\bund\b|\band\b|\bet\b|\by\b|\be\b)\s*""")
}
