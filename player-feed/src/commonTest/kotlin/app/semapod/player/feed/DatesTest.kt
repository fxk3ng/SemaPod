/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Expected values computed independently with Python's datetime. */
class DatesTest {
    @Test
    fun rfc822Variants() {
        assertEquals(1_764_657_000_000, FeedDates.parse("Tue, 02 Dec 2025 07:30:00 +0100"))
        assertEquals(1_764_657_000_000, FeedDates.parse("02 Dec 2025 07:30:00 +01:00")) // no weekday, colon offset
        assertEquals(1_764_678_600_000, FeedDates.parse("Tue, 2 December 2025 07:30:00 EST")) // full month, named zone
        assertEquals(1_764_678_600_000, FeedDates.parse("tue, 02 dec 25 07:30:00 -0500")) // lowercase, 2-digit year
        assertEquals(1_741_194_000_000, FeedDates.parse("Wed, 5 Mar 2025 09:00 PST")) // no seconds
        assertEquals(1_709_251_199_000, FeedDates.parse("Thu, 29 Feb 2024 23:59:59 GMT")) // leap day
        assertEquals(1_764_460_800_000, FeedDates.parse("Sun, 30 Nov 2025")) // date only
        assertEquals(1_764_460_800_000, FeedDates.parse("Sun, 30 Nov 2025 00:00:00 XYZ")) // unknown zone → UTC
    }

    @Test
    fun iso8601Variants() {
        assertEquals(1_748_772_000_000, FeedDates.parse("2025-06-01T12:00:00+02:00"))
        assertEquals(1_752_605_110_000, FeedDates.parse("2025-07-15T18:45:10.250Z")) // fraction dropped
        assertEquals(1_764_460_800_000, FeedDates.parse("2025-11-30"))
    }

    @Test
    fun garbageIsNull() {
        assertNull(FeedDates.parse(null))
        assertNull(FeedDates.parse(""))
        assertNull(FeedDates.parse("last tuesday"))
        assertNull(FeedDates.parse("Tue, 32 Foo 2025 07:30:00 GMT"))
    }

    @Test
    fun durations() {
        assertEquals(3723L, FeedDurations.parseSeconds("1:02:03"))
        assertEquals(3723L, FeedDurations.parseSeconds("62:03"))
        assertEquals(3723L, FeedDurations.parseSeconds("3723"))
        assertEquals(3723L, FeedDurations.parseSeconds("3723.9"))
        assertEquals(3723L, FeedDurations.parseSeconds(" 01:02:03.500 "))
        assertNull(FeedDurations.parseSeconds("1:2:3:4"))
        assertNull(FeedDurations.parseSeconds("about an hour"))
        assertNull(FeedDurations.parseSeconds("-5"))
    }
}
