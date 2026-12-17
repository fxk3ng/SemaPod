/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed.xml

/** XML + common HTML named entities. Feeds use HTML entities without declaring them. */
internal object Entities {
    private const val MAX_NAME = 10
    private const val HEX = 16
    private const val DEC = 10

    @Suppress("ktlint:standard:argument-list-wrapping")
    private val named: Map<String, Int> = mapOf(
        "amp" to 38, "lt" to 60, "gt" to 62, "quot" to 34, "apos" to 39,
        "nbsp" to 160, "iexcl" to 161, "cent" to 162, "pound" to 163, "euro" to 8364, "yen" to 165,
        "copy" to 169, "reg" to 174, "trade" to 8482, "deg" to 176, "plusmn" to 177, "micro" to 181,
        "para" to 182, "middot" to 183, "laquo" to 171, "raquo" to 187, "iquest" to 191, "times" to 215,
        "divide" to 247, "sect" to 167, "ordm" to 186, "ordf" to 170, "frac12" to 189, "frac14" to 188,
        "Agrave" to 192, "Aacute" to 193, "Acirc" to 194, "Atilde" to 195, "Auml" to 196, "Aring" to 197,
        "AElig" to 198, "Ccedil" to 199, "Egrave" to 200, "Eacute" to 201, "Ecirc" to 202, "Euml" to 203,
        "Igrave" to 204, "Iacute" to 205, "Icirc" to 206, "Iuml" to 207, "Ntilde" to 209, "Ograve" to 210,
        "Oacute" to 211, "Ocirc" to 212, "Otilde" to 213, "Ouml" to 214, "Oslash" to 216, "Ugrave" to 217,
        "Uacute" to 218, "Ucirc" to 219, "Uuml" to 220, "Yacute" to 221, "szlig" to 223,
        "agrave" to 224, "aacute" to 225, "acirc" to 226, "atilde" to 227, "auml" to 228, "aring" to 229,
        "aelig" to 230, "ccedil" to 231, "egrave" to 232, "eacute" to 233, "ecirc" to 234, "euml" to 235,
        "igrave" to 236, "iacute" to 237, "icirc" to 238, "iuml" to 239, "ntilde" to 241, "ograve" to 242,
        "oacute" to 243, "ocirc" to 244, "otilde" to 245, "ouml" to 246, "oslash" to 248, "ugrave" to 249,
        "uacute" to 250, "ucirc" to 251, "uuml" to 252, "yacute" to 253, "yuml" to 255,
        "OElig" to 338, "oelig" to 339, "Scaron" to 352, "scaron" to 353,
        "ndash" to 8211, "mdash" to 8212, "lsquo" to 8216, "rsquo" to 8217, "sbquo" to 8218,
        "ldquo" to 8220, "rdquo" to 8221, "bdquo" to 8222, "bull" to 8226, "hellip" to 8230,
        "prime" to 8242, "lsaquo" to 8249, "rsaquo" to 8250, "rarr" to 8594, "larr" to 8592,
        "zwj" to 8205, "zwnj" to 8204, "thinsp" to 8201, "ensp" to 8194, "emsp" to 8195,
    )

    fun decode(raw: String): String {
        if ('&' !in raw) return raw
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            val semi = if (c == '&') raw.indexOf(';', i + 1) else -1
            val cp = if (semi in (i + 2)..(i + MAX_NAME + 2)) resolve(raw.substring(i + 1, semi)) else null
            if (cp != null) {
                appendCodePoint(out, cp)
                i = semi + 1
            } else {
                out.append(c) // bare '&' or unknown entity: keep verbatim
                i++
            }
        }
        return out.toString()
    }

    private fun resolve(name: String): Int? = when {
        name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(HEX)
        name.startsWith("#") -> name.substring(1).toIntOrNull(DEC)
        else -> named[name]
    }?.takeIf { it in 1..MAX_CODE_POINT }

    private const val MAX_CODE_POINT = 0x10FFFF
    private const val SUPPLEMENTARY = 0x10000
    private const val HIGH_SURROGATE = 0xD800
    private const val LOW_SURROGATE = 0xDC00
    private const val TEN_BITS = 10
    private const val LOW_MASK = 0x3FF

    private fun appendCodePoint(sb: StringBuilder, cp: Int) {
        if (cp < SUPPLEMENTARY) {
            sb.append(cp.toChar())
        } else {
            val v = cp - SUPPLEMENTARY
            sb.append((HIGH_SURROGATE + (v shr TEN_BITS)).toChar())
            sb.append((LOW_SURROGATE + (v and LOW_MASK)).toChar())
        }
    }
}
