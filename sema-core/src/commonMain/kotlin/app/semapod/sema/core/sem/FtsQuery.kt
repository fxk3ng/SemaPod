/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sem

/**
 * Turns what a user typed into a safe full-text MATCH expression: every word becomes a quoted term (so FTS
 * operators like OR, NEAR, `-` or a stray quote in the input are plain text), all terms must match, and the last
 * word is a prefix (search as you type). Works for FTS4 and FTS5.
 */
object FtsQuery {
    const val MAX_TERMS = 16

    /** Null when the text has no searchable word. */
    fun build(userText: String): String? {
        val terms = userText.split(NON_WORD).filter { it.isNotEmpty() }.take(MAX_TERMS)
        if (terms.isEmpty()) return null
        return terms.mapIndexed { i, t -> if (i == terms.lastIndex) "\"$t*\"" else "\"$t\"" }.joinToString(" ")
    }

    /** Letters (any script), digits and combining marks form words; everything else separates them. */
    private val NON_WORD = Regex("""[^\p{L}\p{N}\p{M}]+""")
}
