/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import app.semapod.sema.data.download.AutoDownloadCandidate
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.download.StoredDownload
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadPolicyTest {
    private fun c(id: Long, podcast: Long = 1, played: Boolean = false, state: DownloadState? = null) =
        AutoDownloadCandidate(id, podcast, pubDateMs = 1000 - id, played = played, downloadState = state)

    @Test
    fun slotsAreNewestUnplayedPerPodcastAndRemovedKeepsItsSlot() {
        val candidates = listOf(
            c(1, played = true),
            c(2, state = DownloadState.REMOVED),
            c(3, state = DownloadState.DONE),
            c(4),
            c(5),
            c(11, podcast = 2, state = DownloadState.FAILED),
        )
        val slots = DownloadPolicy.autoSlots(candidates, keepPerPodcast = 3)
        assertEquals(listOf(2L, 3L, 4L, 11L), slots.map { it.episodeId })
        assertEquals(listOf(4L, 11L), DownloadPolicy.toEnqueue(slots)) // REMOVED and DONE are skipped
    }

    private fun s(
        id: Long,
        bytes: Long = 100,
        auto: Boolean = true,
        played: Boolean = false,
        pub: Long = id,
        completed: Long = id,
    ) = StoredDownload(id, 1, "$id.mp3", bytes, auto, pub, completed, played)

    @Test
    fun deleteAfterPlayedAndSlotDropouts() {
        val stored = listOf(s(1, played = true), s(2), s(3), s(4, auto = false))
        val out = DownloadPolicy.evictions(
            stored,
            limitBytes = null,
            deleteAfterPlayed = true,
            autoKeep = setOf(3),
            protectedIds = emptySet(),
        )
        // 1 played; 2 auto but out of its slots; 4 is manual → kept
        assertEquals(listOf(1L, 2L), out)
    }

    @Test
    fun storageLimitEvictsPlayedThenOldestAutoThenOldestManual() {
        val stored = listOf(
            s(1, auto = false, completed = 5),
            s(2, auto = false, completed = 1),
            s(3, pub = 30),
            s(4, pub = 10),
            s(5, played = true),
        )
        val out = DownloadPolicy.evictions(
            stored,
            limitBytes = 150,
            deleteAfterPlayed = false,
            autoKeep = setOf(3, 4),
            protectedIds = emptySet(),
        )
        // 500 bytes → ≤150: played 5, auto 4 (older), auto 3, manual 2 (older completion) → 100 left
        assertEquals(listOf(5L, 4L, 3L, 2L), out)
    }

    @Test
    fun queuedEpisodesAreNeverEvicted() {
        val stored = listOf(s(1, played = true), s(2), s(3))
        val out = DownloadPolicy.evictions(
            stored,
            limitBytes = 0,
            deleteAfterPlayed = true,
            autoKeep = emptySet(),
            protectedIds = setOf(1, 3),
        )
        assertEquals(listOf(2L), out)
    }

    @Test
    fun fileNames() {
        assertEquals("7.mp3", DownloadPolicy.fileName(7, "https://cdn.example.org/a/ep.MP3?x=1", null))
        assertEquals("7.m4a", DownloadPolicy.fileName(7, "https://track.example.org/redirect/abc", "audio/x-m4a"))
        assertEquals("7.audio", DownloadPolicy.fileName(7, "https://cdn.example.org/play", null))
        assertEquals("7.mp3", DownloadPolicy.fileName(7, "https://cdn.example.org/ep.php", "audio/mpeg; charset=x"))
    }
}
