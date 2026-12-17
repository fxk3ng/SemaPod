/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.listening

/** Minutes by weekday (Monday first) and hour of the day, in milliseconds: `cells[weekday * 24 + hour]`. */
data class Rhythm(val cells: List<Long>) {
    val maxMs: Long get() = cells.maxOrNull() ?: 0

    /** Weekday (0 is Monday) and hour with the most listening; null when there is none. */
    val busiest: Pair<Int, Int>?
        get() = cells.indices.maxByOrNull { cells[it] }?.takeIf { cells[it] > 0 }
            ?.let { it / ListeningStats.HOURS to it % ListeningStats.HOURS }
}

/** Time saved, by what saved it. Playing slower than normal costs time; it is not held against the total. */
data class Saved(val speedMs: Long = 0, val silenceMs: Long = 0, val adMs: Long = 0) {
    val totalMs: Long get() = speedMs + silenceMs + adMs

    companion object {
        fun of(speedMs: Long, silenceMs: Long, adMs: Long) =
            Saved(speedMs.coerceAtLeast(0), silenceMs.coerceAtLeast(0), adMs.coerceAtLeast(0))
    }
}

/** The last seven days, today included. */
data class Recap(
    /** Heard per day, oldest first; the last is today. */
    val days: List<Long>,
    val heardMs: Long,
    /** Heard in the seven days before. */
    val beforeMs: Long,
    val savedMs: Long,
    /** Heard by episode, most first. */
    val episodes: List<Pair<Long, Long>>,
)

/**
 * What the dashboard says about listening (S4-08). `offsetMs` gives the local time's distance from UTC at an
 * instant, so a summer evening stays an evening in winter.
 */
object ListeningStats {
    const val HOURS = 24
    const val DAYS = 7
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = HOURS * HOUR_MS

    /** 1970-01-01 was a Thursday. */
    private const val EPOCH_WEEKDAY = 3

    /** Stretches this close are one sitting: a pause, or the next episode. */
    private const val SESSION_GAP_MS = 10 * 60_000L

    /** A quick try of an episode says nothing about how long someone usually listens. */
    private const val MIN_SESSION_MS = 3 * 60_000L
    private const val MIN_SESSIONS = 5
    private const val RECENT_SESSIONS = 30

    /** How much of an episode goes by in a usual sitting: the median of the latest ones; null with too few. */
    fun usualSessionMs(stretches: List<Stretch>): Long? {
        val sessions = mutableListOf<Long>()
        var end = Long.MIN_VALUE
        stretches.sortedBy { it.startMs }.forEach { s ->
            val went = s.heardMs + s.speedMs
            if (end != Long.MIN_VALUE && s.startMs - end < SESSION_GAP_MS) {
                sessions[sessions.lastIndex] += went
            } else {
                sessions += went
            }
            end = maxOf(end, s.endMs)
        }
        val usual = sessions.filter { it >= MIN_SESSION_MS }.takeLast(RECENT_SESSIONS).sorted()
        return usual.takeIf { it.size >= MIN_SESSIONS }?.let { it[it.size / 2] }
    }

    fun rhythm(stretches: List<Stretch>, offsetMs: (Long) -> Long): Rhythm {
        val cells = LongArray(DAYS * HOURS)
        stretches.forEach { s ->
            s.byHour(offsetMs) { hour, heard ->
                val weekday = (hour.floorDiv(HOURS.toLong()) + EPOCH_WEEKDAY).mod(DAYS)
                cells[weekday * HOURS + hour.mod(HOURS)] += heard
            }
        }
        return Rhythm(cells.toList())
    }

    fun recap(stretches: List<Stretch>, nowMs: Long, offsetMs: (Long) -> Long): Recap {
        val today = (nowMs + offsetMs(nowMs)).floorDiv(DAY_MS)
        val days = LongArray(2 * DAYS)
        stretches.forEach { s ->
            s.byHour(offsetMs) { hour, heard ->
                val ago = today - hour.floorDiv(HOURS.toLong())
                if (ago in days.indices) days[days.lastIndex - ago.toInt()] += heard
            }
        }
        val week = stretches.filter { today - (it.endMs + offsetMs(it.endMs)).floorDiv(DAY_MS) in 0 until DAYS }
        return Recap(
            days = days.takeLast(DAYS),
            heardMs = days.takeLast(DAYS).sum(),
            beforeMs = days.take(DAYS).sum(),
            savedMs = Saved.of(week.sumOf { it.speedMs }, week.sumOf { it.silenceMs }, week.sumOf { it.adMs }).totalMs,
            episodes = week.groupBy { it.episodeId }.map { (id, of) -> id to of.sumOf { it.heardMs } }
                .sortedByDescending { it.second },
        )
    }

    /** Calls [add] with each local hour (counted from 1970) the stretch touches and its share of the time heard. */
    private inline fun Stretch.byHour(offsetMs: (Long) -> Long, add: (hour: Long, heardMs: Long) -> Unit) {
        val offset = offsetMs(startMs)
        val from = startMs + offset
        val span = endMs - startMs
        val first = from.floorDiv(HOUR_MS)
        val last = maxOf(first, (from + span - 1).floorDiv(HOUR_MS))
        for (hour in first..last) {
            val inside = minOf(from + span, (hour + 1) * HOUR_MS) - maxOf(from, hour * HOUR_MS)
            add(hour, if (span > 0) heardMs * inside / span else heardMs)
        }
    }
}
