/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.test.utils.FakeDataSet
import androidx.media3.test.utils.FakeDataSource
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StreamCacheTest {
    private val streams = StreamCache(ApplicationProvider.getApplicationContext())
    private val bytes = ByteArray(10_000) { (it * 7).toByte() }
    private val uri = Uri.parse("https://example.org/episode.mp3")
    private val host = FakeDataSet().apply { newData(uri).appendReadData(bytes) }

    @After
    fun close() = streams.cache.release()

    /**
     * Fetches [length] bytes from [position] into the cache, as the prefetch's window does; without a length to
     * the end, as the player and the whole-file prefetch do (only such a read tells the cache the file's length).
     */
    private fun fetch(position: Long = 0, length: Long = C.LENGTH_UNSET.toLong()) {
        val source = CacheDataSource.Factory().setCache(streams.cache)
            .setUpstreamDataSourceFactory(FakeDataSource.Factory().setFakeDataSet(host))
            .createDataSource()
        val spec = DataSpec.Builder().setUri(uri).setKey(PlayedAudio.keyOf(EP)).setPosition(position)
            .setLength(length).build()
        CacheWriter(source, spec, null, null).cache()
    }

    @Test
    fun aWholeFetchIsCompleteAndItsCopyIsTheSameBytesEveryTime() {
        fetch()
        assertTrue(streams.isComplete(EP))
        assertEquals(bytes.size.toLong(), streams.length(EP))
        val copy = File(ApplicationProvider.getApplicationContext<android.content.Context>().filesDir, "ep.audio")
        assertTrue(streams.copyComplete(EP, copy))
        assertArrayEquals(bytes, copy.readBytes())
        assertEquals(StreamCache.COPY_MTIME, copy.lastModified())
        assertTrue(streams.copyComplete(EP, copy)) // already there: kept as it is
    }

    @Test
    fun clearingKeepsTheQueue() {
        fetch()
        streams.clear(keep = listOf(EP))
        assertTrue(streams.isComplete(EP))
        assertEquals(bytes.size.toLong(), streams.bytes)
        streams.clear(keep = listOf(EP + 1))
        assertEquals(0L, streams.bytes)
    }

    @Test
    fun aWindowIsNotCompleteAndIsNotCopied() {
        assertNull(streams.length(EP))
        fetch(position = 0, length = 4_000)
        assertFalse(streams.isComplete(EP))
        assertFalse(streams.copyComplete(EP, File.createTempFile("episode", ".audio")))
    }

    @Test
    fun aDayOldPartIsForgottenButAFreshPartAndACompleteFileStay() {
        fetch(position = 0, length = 4_000)
        val part = streams.cache.getCachedSpans(PlayedAudio.keyOf(EP)).first().file!!
        streams.forgetIfStale(EP, nowMs = part.lastModified() + 60_000)
        assertTrue(streams.cache.getCachedSpans(PlayedAudio.keyOf(EP)).isNotEmpty())
        streams.forgetIfStale(EP, nowMs = part.lastModified() + StreamCache.STALE_MS + 1)
        assertTrue(streams.cache.getCachedSpans(PlayedAudio.keyOf(EP)).isEmpty())

        fetch()
        streams.forgetIfStale(EP, nowMs = Long.MAX_VALUE / 2)
        assertTrue(streams.isComplete(EP))
    }

    /** S5-27b: the look-ahead's copy grows with the cached start; a gap ends the start, a later part waits. */
    @Test
    fun theCachedStartIsCopiedAsItGrowsAndAGapEndsIt() {
        // The player's first open told the cache the file's length.
        val known = ContentMetadataMutations()
        ContentMetadataMutations.setContentLength(known, bytes.size.toLong())
        streams.cache.applyContentMetadataMutations(PlayedAudio.keyOf(EP), known)
        val copy = File.createTempFile("episode", ".prefix").apply { delete() }

        fetch(position = 0, length = 4_000)
        fetch(position = 8_000, length = 1_000) // ahead of a gap: not part of the start yet
        assertEquals(4_000L, streams.prefixLength(EP))
        assertEquals(4_000L, streams.appendPrefix(EP, copy))
        assertArrayEquals(bytes.copyOfRange(0, 4_000), copy.readBytes())

        fetch(position = 4_000, length = 4_000)
        assertEquals(9_000L, streams.prefixLength(EP))
        assertEquals(9_000L, streams.appendPrefix(EP, copy))
        assertArrayEquals(bytes.copyOfRange(0, 9_000), copy.readBytes())
    }

    @Test
    fun onWiFiTheWholeFileOnMobileDataTenMinutesAheadOfThePlayHead() {
        assertNull(PrefetchPlan.range(unmetered = true, positionMs = 0, durationMs = 3_600_000, length = 57_600_000))
        // 128 kbit/s: 16 bytes per ms. At 20 min: from 19:30 to 30:00.
        val window = PrefetchPlan.range(
            unmetered = false,
            positionMs = 1_200_000,
            durationMs = 3_600_000,
            length = 57_600_000,
        )
        assertEquals(1_170_000L * 16..1_800_000L * 16, window)
        // Near the end the window stops at the last byte; before the length is known there is nothing to plan.
        assertEquals(57_599_999L, PrefetchPlan.range(false, 3_500_000, 3_600_000, 57_600_000)!!.last)
        assertNull(PrefetchPlan.range(unmetered = false, positionMs = 0, durationMs = 3_600_000, length = null))
    }

    private companion object {
        const val EP = 42L
    }
}
