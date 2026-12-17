/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber") // byte values of BOMs and code-page tables are the spec

package app.semapod.player.feed

/**
 * Bytes → String for feeds, without a JVM charset API (KMP). Order: BOM, then the XML declaration's
 * encoding, then UTF-8. Supports UTF-8, UTF-16 LE/BE, ISO-8859-1, windows-1252 and ISO-8859-15, which
 * covers what podcast hosts actually send; anything else is decoded as UTF-8 with a warning.
 */
internal object FeedCharsets {
    data class Decoded(val text: String, val encoding: String, val warning: String? = null)

    fun decode(bytes: ByteArray): Decoded {
        bom(bytes)?.let { return it }
        val declared = declaredEncoding(bytes)?.lowercase()
        return when (declared) {
            null, "utf-8", "utf8" -> Decoded(bytes.decodeToString(), "utf-8")
            "iso-8859-1", "latin1", "latin-1", "us-ascii", "ascii" -> Decoded(singleByte(bytes, null), "iso-8859-1")
            "windows-1252", "cp1252" -> Decoded(singleByte(bytes, CP1252), "windows-1252")
            "iso-8859-15", "latin-9" -> Decoded(singleByte(bytes, null, iso885915 = true), "iso-8859-15")
            "utf-16", "utf-16le" -> Decoded(utf16(bytes, 0, littleEndian = true), "utf-16le")
            "utf-16be" -> Decoded(utf16(bytes, 0, littleEndian = false), "utf-16be")
            else -> Decoded(bytes.decodeToString(), "utf-8", "unsupported encoding '$declared', decoded as UTF-8")
        }
    }

    private fun bom(b: ByteArray): Decoded? = when {
        b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() ->
            Decoded(b.decodeToString(3, b.size), "utf-8")

        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> Decoded(
            utf16(b, 2, littleEndian = true),
            "utf-16le",
        )

        b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> Decoded(
            utf16(b, 2, littleEndian = false),
            "utf-16be",
        )

        else -> null
    }

    private val ENCODING = Regex("""encoding\s*=\s*["']([A-Za-z0-9._:-]+)["']""")

    private fun declaredEncoding(b: ByteArray): String? {
        val head = singleByte(b.copyOfRange(0, minOf(b.size, 256)), null)
        if (!head.trimStart().startsWith("<?xml")) return null
        return ENCODING.find(head.substringBefore("?>"))?.groupValues?.get(1)
    }

    private fun singleByte(b: ByteArray, highTable: CharArray?, iso885915: Boolean = false): String {
        val sb = StringBuilder(b.size)
        for (byte in b) {
            val v = byte.toInt() and 0xFF
            sb.append(
                when {
                    highTable != null && v in 0x80..0x9F -> highTable[v - 0x80]
                    iso885915 -> ISO_8859_15[v] ?: v.toChar()
                    else -> v.toChar()
                },
            )
        }
        return sb.toString()
    }

    private fun utf16(b: ByteArray, start: Int, littleEndian: Boolean): String {
        val sb = StringBuilder((b.size - start) / 2)
        var i = start
        while (i + 1 < b.size) {
            val lo = b[i].toInt() and 0xFF
            val hi = b[i + 1].toInt() and 0xFF
            sb.append((if (littleEndian) (hi shl 8) or lo else (lo shl 8) or hi).toChar())
            i += 2
        }
        return sb.toString()
    }

    /** windows-1252 0x80–0x9F; undefined slots map to U+FFFD. */
    private val CP1252 = charArrayOf(
        '€', '�', '‚', 'ƒ', '„', '…', '†', '‡', 'ˆ', '‰', 'Š', '‹', 'Œ', '�', 'Ž', '�',
        '�', '‘', '’', '“', '”', '•', '–', '—', '˜', '™', 'š', '›', 'œ', '�', 'ž', 'Ÿ',
    )

    private val ISO_8859_15 = mapOf(
        0xA4 to '€',
        0xA6 to 'Š',
        0xA8 to 'š',
        0xB4 to 'Ž',
        0xB8 to 'ž',
        0xBC to 'Œ',
        0xBD to 'œ',
        0xBE to 'Ÿ',
    )
}
