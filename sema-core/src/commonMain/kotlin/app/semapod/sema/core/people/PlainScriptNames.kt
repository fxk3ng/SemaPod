/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

/**
 * Names after a label like "ゲスト：" or "ضيف الحلقة:" (S5-47). Arabic, Hindi, Chinese, Japanese, Korean and Thai have
 * no capitals, so [PersonNames.looksLikeName] can't tell a name there. Only a label with a colon counts, and what
 * follows it up to the next separator has to be short. A comma ends the list: after it come as often a job as another
 * name.
 */
internal object PlainScriptNames {
    private const val MAX_LETTERS = 24
    private const val MAX_PARTS = 4
    private const val MAX_NAMES = 4
    private val COLON = Regex("""^\s*[：:]?\s*""")
    private val SEPARATOR = Regex("""\s*[、;；/／&＆|｜]\s*|\s+(?:و(?=\S)|और |및 |と |และ)""")
    private val ENDS = Regex("""[\n。.．!！?？,，،(（\[【「《–—-]""")

    fun after(text: String, label: Regex): List<String> = label.findAll(text).flatMap { m ->
        val rest = text.substring(m.range.last + 1)
        val colon = m.value.trimEnd().lastOrNull() in ":：" || COLON.find(rest)?.value?.any { it in ":：" } == true
        if (!colon) return@flatMap emptyList()
        rest.replaceFirst(COLON, "").split(ENDS, limit = 2).first().split(SEPARATOR).map { it.trim() }
            .take(MAX_NAMES).takeWhile(::plausible)
    }.toList()

    private fun plausible(name: String): Boolean = name.length in 2..MAX_LETTERS &&
        name.split(' ').size <= MAX_PARTS &&
        name.all { it.isLetter() || it.isWhitespace() || it in "・·．" || it.category in MARKS } &&
        name.any { it.isLetter() } && name.none { it.isUpperCase() || it.isLowerCase() }

    private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)

    private operator fun String.contains(c: Char?): Boolean = c != null && indexOf(c) >= 0
}
