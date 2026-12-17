/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.llm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomLlmCacheTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private var now = 0L

    @After
    fun close() = db.close()

    @Test
    fun storesPerStageModelAndHashAndPrunesTheLeastRecentlyUsed() = runTest {
        val cache = RoomLlmCache(db.llmCacheDao(), { ++now }, maxRows = 1_000)
        cache.put("titles", "nano", "h1", "A")
        cache.put("titles", "gemma", "h1", "B")
        assertEquals("A", cache.get("titles", "nano", "h1"))
        assertEquals("B", cache.get("titles", "gemma", "h1"))
        assertNull(cache.get("summary", "nano", "h1"))
        cache.put("titles", "nano", "h1", "A2")
        assertEquals("A2", cache.get("titles", "nano", "h1"))

        // Over the cap the least recently used rows go; a row read recently survives.
        val small = RoomLlmCache(db.llmCacheDao(), { ++now }, maxRows = 3, pruneSlack = 0)
        small.put("map", "nano", "a", "1") // the table now holds 3 rows
        small.get("titles", "gemma", "h1") // touched: more recent than "titles/nano/h1"
        small.put("map", "nano", "b", "2") // 4 rows > 3 → the oldest goes
        assertNull(small.get("titles", "nano", "h1"))
        assertEquals(
            listOf("B", "1", "2"),
            listOf(small.get("titles", "gemma", "h1"), small.get("map", "nano", "a"), small.get("map", "nano", "b")),
        )
        assertEquals(3, db.llmCacheDao().count())
    }
}
