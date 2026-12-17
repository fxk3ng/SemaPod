/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.notify

import app.semapod.sema.data.library.NewEpisode
import app.semapod.sema.data.library.NewEpisodeDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class NewEpisodeAlertsTest {
    /** Episodes by firstSeenMs; [notify] says which podcasts have the bell on. */
    private class FakeDao(var seen: List<Pair<Long, Long>>, val notify: Set<Long>) : NewEpisodeDao {
        override suspend fun setNotifyNew(podcastId: Long, enabled: Boolean) = Unit

        override fun observeNotifyNew(podcastId: Long): Flow<Boolean?> = emptyFlow()

        override suspend fun setPlayHostReads(podcastId: Long, enabled: Boolean) = Unit

        override fun observePlayHostReads(podcastId: Long): Flow<Boolean?> = emptyFlow()

        override fun observePlayHostReadsOfEpisode(episodeId: Long): Flow<Boolean?> = emptyFlow()

        override suspend fun setEnhanceSpeech(podcastId: Long, enabled: Boolean) = Unit

        override fun observeEnhanceSpeech(podcastId: Long): Flow<Boolean?> = emptyFlow()

        override suspend fun setEnhanceSpeechOfEpisode(episodeId: Long, enabled: Boolean) = Unit

        override fun observeEnhanceSpeechOfEpisode(episodeId: Long): Flow<Boolean?> = emptyFlow()

        override suspend fun latestFirstSeen(): Long? = seen.maxOfOrNull { it.second }

        override suspend fun since(sinceMs: Long, upToMs: Long, limit: Int) = seen
            .filter { (podcast, t) -> podcast in notify && t > sinceMs && t <= upToMs }
            .sortedByDescending { it.second }
            .take(limit)
            .map { (podcast, t) -> NewEpisode(t, podcast, "e$t", "p$podcast", t) }
    }

    private class Mark(var value: Long? = null) : Watermark {
        override fun get() = value

        override fun set(value: Long) {
            this.value = value
        }
    }

    private val posted = mutableListOf<List<Long>>()

    @Test
    fun firstCheckOnlySetsTheWatermark() = runBlocking {
        val mark = Mark()
        NewEpisodeAlerts(FakeDao(listOf(1L to 100L, 1L to 200L), setOf(1)), mark) {
            posted +=
                it.map { e -> e.episodeId }
        }
            .check()
        assertEquals(200L, mark.value)
        assertEquals(emptyList<List<Long>>(), posted)
    }

    @Test
    fun notifiesOnlyNewEpisodesOfPodcastsWithTheBell() = runBlocking {
        val dao = FakeDao(listOf(1L to 100L, 2L to 100L), setOf(1))
        val mark = Mark(100)
        val alerts = NewEpisodeAlerts(dao, mark) { posted += it.map { e -> e.episodeId } }
        dao.seen = dao.seen + listOf(1L to 300L, 2L to 310L, 1L to 320L)
        alerts.check()
        assertEquals(listOf(listOf(320L, 300L)), posted)
        assertEquals(320L, mark.value)
        alerts.check() // nothing new since
        assertEquals(1, posted.size)
    }

    @Test
    fun bellSwitchedOnLaterDoesNotNotifyOlderEpisodes() = runBlocking {
        // Podcast 2's episode arrived while its bell was off; the watermark moved past it anyway.
        val notify = mutableSetOf(1L)
        val dao = object : NewEpisodeDao by FakeDao(listOf(2L to 300L), notify) {}
        val mark = Mark(100)
        NewEpisodeAlerts(dao, mark) { posted += it.map { e -> e.episodeId } }.check()
        notify += 2L
        NewEpisodeAlerts(dao, mark) { posted += it.map { e -> e.episodeId } }.check()
        assertEquals(emptyList<List<Long>>(), posted)
    }
}
