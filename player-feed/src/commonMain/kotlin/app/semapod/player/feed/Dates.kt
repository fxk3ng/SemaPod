/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber") // calendar arithmetic

package app.semapod.player.feed

import kotlin.math.roundToLong

/**
 * Feed timestamps → epoch milliseconds (UTC). RFC 822/1123 as RSS requires, plus what hosts actually
 * emit: missing weekday or seconds, full month names, 2-digit years, named US/EU zones, "+01:00", and
 * ISO 8601 (Atom, some RSS). Unparseable → null; unknown zone names → UTC.
 */
object FeedDates {
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val ZONES = mapOf(
        "z" to 0, "ut" to 0, "utc" to 0, "gmt" to 0, "wet" to 0, "bst" to 60, "ist" to 60,
        "cet" to 60, "met" to 60, "cest" to 120, "mest" to 120, "eet" to 120, "eest" to 180,
        "est" to -300, "edt" to -240, "cst" to -360, "cdt" to -300, "mst" to -420, "mdt" to -360,
        "pst" to -480, "pdt" to -420, "akst" to -540, "akdt" to -480, "hst" to -600,
        "aest" to 600, "aedt" to 660, "jst" to 540,
    )
    private val RFC822 = Regex(
        """^(?:[A-Za-z]+,?\s*)?""" + // optional weekday
            """(\d{1,2})[\s-]+([A-Za-z]+)\.?[\s-]+(\d{2,4})""" + // day, month name, year
            """(?:\s+(\d{1,2}):(\d{2})(?::(\d{2}))?)?\s*(.*)$""", // optional time, zone
    )
    private val ISO8601 = Regex(
        """^(\d{4})-(\d{2})-(\d{2})""" + // date
            """(?:[T ](\d{2}):(\d{2})(?::(\d{2})(?:[.,]\d+)?)?)?""" + // optional time, fraction dropped
            """\s*(Z|[+-]\d{2}:?\d{2}|[+-]\d{2})?$""", // optional zone
        RegexOption.IGNORE_CASE,
    )

    fun parse(raw: String?): Long? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return iso(s) ?: rfc822(s)
    }

    private fun rfc822(s: String): Long? {
        val g = RFC822.find(s)?.groupValues ?: return null
        val month = MONTHS.indexOf(g[2].take(3).lowercase()) + 1
        val year = g[3].toInt().let { if (g[3].length == 2) (if (it < 50) 2000 + it else 1900 + it) else it }
        return if (month ==
            0
        ) {
            null
        } else {
            epochMs(year, month, g[1].toInt(), g.subList(4, 7), zoneOffset(g[7].trim()) ?: 0)
        }
    }

    private fun iso(s: String): Long? {
        val g = ISO8601.find(s)?.groupValues ?: return null
        return epochMs(g[1].toInt(), g[2].toInt(), g[3].toInt(), g.subList(4, 7), zoneOffset(g[7]) ?: 0)
    }

    /** Epoch ms → RFC 822 in GMT, e.g. "Tue, 02 Dec 2025 06:30:00 GMT" (Hinnant's civil_from_days). */
    fun formatRfc822(epochMs: Long): String {
        val days = epochMs.floorDiv(86_400_000L)
        val secOfDay = epochMs.mod(86_400_000L) / 1000
        val z = days + 719_468
        val era = (if (z >= 0) z else z - 146_096) / 146_097
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = doy - (153 * mp + 2) / 5 + 1
        val month = if (mp < 10) mp + 3 else mp - 9
        val year = yoe + era * 400 + if (month <= 2) 1 else 0
        val weekday = WEEKDAYS[(days + 4).mod(7L).toInt()] // 1970-01-01 was a Thursday
        fun two(v: Long) = v.toString().padStart(2, '0')
        val time = "${two(secOfDay / 3600)}:${two(secOfDay / 60 % 60)}:${two(secOfDay % 60)}"
        val monthName = MONTHS[(month - 1).toInt()].replaceFirstChar { it.uppercase() }
        return "$weekday, ${two(day)} $monthName $year $time GMT"
    }

    private val WEEKDAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

    /** "+0100", "-05:00", "+01", "Z", or a zone name → minutes east of UTC; empty → 0, unknown → null. */
    private fun zoneOffset(z: String): Int? {
        val token = z.split(' ').first()
        return when {
            token.isEmpty() -> 0
            token[0] == '+' || token[0] == '-' -> numericOffset(token)
            else -> ZONES[token.lowercase()]
        }
    }

    private fun numericOffset(token: String): Int? {
        val digits = token.substring(1).replace(":", "")
        val h = digits.take(2).toIntOrNull() ?: return null
        val m = digits.drop(2).take(2).toIntOrNull() ?: 0
        return (if (token[0] == '-') -1 else 1) * (h * 60 + m)
    }

    /**
     * Proleptic Gregorian civil date → epoch ms (Howard Hinnant's days_from_civil).
     * [time] holds hour/minute/second as captured; blanks count as 0.
     */
    private fun epochMs(y: Int, m: Int, d: Int, time: List<String>, offsetMin: Int): Long? {
        val (hh, mm, ss) = time.map { it.toIntOrNull() ?: 0 }
        val valid = listOf(m in 1..12, d in 1..31, hh in 0..24, mm in 0..59, ss in 0..60).all { it }
        if (!valid) return null
        val yy = if (m <= 2) y - 1 else y
        val era = (if (yy >= 0) yy else yy - 399) / 400
        val yoe = yy - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        val days = era.toLong() * 146_097 + doe - 719_468
        return ((days * 86_400 + hh * 3_600L + mm * 60L + ss) - offsetMin * 60L) * 1000
    }
}

/** itunes:duration → seconds. "1:02:03", "62:03", "3723", "3723.5"; anything else → null. */
object FeedDurations {
    fun parseSeconds(raw: String?): Long? = parseMillis(raw)?.let { it / MS_PER_S }

    /** `[[HH:]MM:]SS[.fff]` (also itunes:duration and psc normal play time) → ms; null when malformed. */
    fun parseMillis(raw: String?): Long? {
        val parts =
            raw?.trim()?.takeIf { it.isNotEmpty() }?.split(':')?.map { it.trim().toDoubleOrNull() } ?: return null
        val nums = parts.filterNotNull()
        val valid = nums.size == parts.size && nums.size <= 3 && nums.all { it >= 0 }
        return if (valid) (nums.fold(0.0) { acc, p -> acc * 60 + p } * MS_PER_S).roundToLong() else null
    }

    private const val MS_PER_S = 1000L
}
