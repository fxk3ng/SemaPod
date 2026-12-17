/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

/**
 * Decodes the HTML entities directories leave in plain-text fields (fyyd: "Patmore&#039;s Potcast"):
 * numeric (decimal and hex) and the few named ones that occur in titles.
 */
internal object HtmlText {
    private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "ndash" to "–", "mdash" to "—", "hellip" to "…", "auml" to "ä", "ouml" to "ö", "uuml" to "ü",
        "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü", "szlig" to "ß",
    )

    fun decode(text: String): String = ENTITY.replace(text) { m ->
        val name = m.groupValues[1]
        val code = when {
            name.startsWith("#x") || name.startsWith("#X") -> name.drop(2).toIntOrNull(HEX)
            name.startsWith("#") -> name.drop(1).toIntOrNull()
            else -> null
        }
        when {
            code != null && code in 1..MAX_CODE_POINT -> codePointToString(code)
            else -> NAMED[name] ?: m.value
        }
    }

    private fun codePointToString(code: Int): String = if (code < SUPPLEMENTARY) {
        code.toChar().toString()
    } else {
        val c = code - SUPPLEMENTARY
        charArrayOf(
            (HIGH_SURROGATE + (c shr SURROGATE_BITS)).toChar(),
            (LOW_SURROGATE + (c and SURROGATE_MASK)).toChar(),
        )
            .concatToString()
    }

    private const val HEX = 16
    private const val MAX_CODE_POINT = 0x10FFFF
    private const val SUPPLEMENTARY = 0x10000
    private const val HIGH_SURROGATE = 0xD800
    private const val LOW_SURROGATE = 0xDC00
    private const val SURROGATE_BITS = 10
    private const val SURROGATE_MASK = 0x3FF
}
