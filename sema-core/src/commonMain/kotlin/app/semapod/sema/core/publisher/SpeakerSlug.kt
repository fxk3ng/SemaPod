/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import app.semapod.sema.core.people.PersonNames

/**
 * Speaker ids where a transcript should name the speaker: Podlove's Podcasting 2.0 JSON writes the contributor's
 * slug ("anna-berg", "annaberg") where its WebVTT of the same episode writes "Anna Berg" (S5-73).
 */
object SpeakerSlug {
    private val SLUG = Regex("""^[a-z0-9]+(?:[-_.][a-z0-9]+)*$""")
    private val SEPARATOR = Regex("[-_.]")

    /** Lower case letters and digits, maybe joined by `-`, `_` or `.`: an id, not a name. */
    fun isSlug(label: String): Boolean = SLUG.matches(label) && label.any { it.isLetter() }

    /**
     * The name to show for [label]: the person among [people] the slug stands for (the episode's cast, compared
     * without spaces and separators, so "annaberg" finds "Anna Berg"); else the slug's parts capitalised
     * ("anna-berg" → "Anna Berg"). A label that is no slug stays as it is.
     */
    fun name(label: String, people: Collection<String> = emptyList()): String {
        if (!isSlug(label)) return label
        val key = compact(label)
        return people.firstOrNull { key in keys(it) }
            ?: label.split(SEPARATOR).joinToString(" ") { part -> part.replaceFirstChar { it.uppercaseChar() } }
    }

    /** [name] folded both ways a slug may spell umlauts: "Jörg" as "jorg" and as "joerg" (WordPress, German). */
    private fun keys(name: String) =
        setOf(compact(name), compact(UMLAUT.fold(name.lowercase()) { n, (u, e) -> n.replace(u, e) }))

    private fun compact(name: String) = PersonNames.key(name).filter { it.isLetterOrDigit() }

    private val UMLAUT = listOf("ä" to "ae", "ö" to "oe", "ü" to "ue")
}
