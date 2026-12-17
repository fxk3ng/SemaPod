/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import app.semapod.sema.data.library.JournalRow
import app.semapod.sema.data.library.PodcastWithCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class JournalModelTest {
    private val zone = ZoneId.of("Europe/Berlin")

    /** Tuesday 8 December 2026, 09:30 in Berlin. */
    private val now = ZonedDateTime.of(2026, 12, 8, 9, 30, 0, 0, zone).toInstant().toEpochMilli()

    private fun at(day: Int, hour: Int) =
        ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun row(id: Long, ms: Long, categories: String? = "News", notes: String? = null) = JournalRow(
        episodeId = id, podcastId = 1, title = "Folge $id", pubDateMs = ms, durationS = null, imageUrl = null,
        summary = notes, contentHtml = null, podcastTitle = "Show", podcastImageUrl = "https://img/show",
        categories = categories, aiSummary = null, aiTldr = null, completed = null, positionMs = null,
    )

    @Test
    fun periodsReachBackADayOrWholeCalendarDays() {
        assertEquals(now - 86_400_000L, Journal.since(JournalPeriod.DAY, now, zone))
        assertEquals(at(2, 0), Journal.since(JournalPeriod.WEEK, now, zone))
        assertEquals(
            ZonedDateTime.of(2026, 11, 9, 0, 0, 0, 0, zone).toInstant().toEpochMilli(),
            Journal.since(JournalPeriod.MONTH, now, zone),
        )
    }

    @Test
    fun aWeekIsSectionedByDayAndAMonthByWeekNewestFirst() {
        val rows = listOf(row(1, at(8, 6)), row(2, at(7, 20)), row(3, at(7, 7)), row(4, at(3, 12)))
        val week = Journal.page(rows, JournalPeriod.WEEK, zone)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 3)),
            week.sections.map { it.start },
        )
        assertEquals(listOf(2L, 3L), week.sections[1].stories.map { it.episodeId })
        val month = Journal.page(rows, JournalPeriod.MONTH, zone)
        // Monday 7 December holds 8 and 7 December; Thursday 3 December belongs to the week of 30 November.
        assertEquals(listOf(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 11, 30)), month.sections.map { it.start })
        assertTrue(month.sections.all { it.byWeek })
        assertEquals(4, month.count)
    }

    @Test
    fun categoriesAreTheMainOnesMostStoriesFirstAndFilter() {
        val rows = listOf(
            row(1, at(8, 6), "Technology\nTrue Crime"),
            row(2, at(8, 5), "news\nPolitics"),
            row(3, at(7, 5), "News"),
            row(4, at(7, 4), null),
        )
        val page = Journal.page(rows, JournalPeriod.WEEK, zone)
        assertEquals(listOf("News", "Technology"), page.categories)
        val tech = page.only("Technology")
        assertEquals(listOf(1L), tech.sections.flatMap { s -> s.stories.map { it.episodeId } })
        assertEquals(page, page.only(null))
    }

    @Test
    fun storiesTakeTheEpisodeArtElseTheShowsAndATeaserFromTheNotes() {
        val s = Journal.story(
            row(1, at(8, 6), notes = "Wir sprechen über die Rückkehr von Wetten, dass..? und den BND."),
        )
        assertEquals("https://img/show", s.imageUrl)
        assertEquals("Wir sprechen über die Rückkehr von Wetten, dass..? und den BND.", s.teaser)
        assertFalse(s.analysed)
        assertEquals("News", s.category)
    }

    @Test
    fun theListIsHeadedByWhenEachShowLastReleased() {
        fun show(id: Long, newest: Long?) =
            PodcastWithCount(id, "u$id", "S$id", null, null, null, null, false, 1, newest)
        val list = listOf(
            show(1, at(8, 6)),
            show(2, at(7, 23)),
            show(3, at(4, 8)),
            show(4, at(1, 8)),
            show(5, now - 40L * 86_400_000L),
            show(6, null),
        )
        assertEquals(
            listOf(
                Recency.TODAY,
                Recency.YESTERDAY,
                Recency.THIS_WEEK,
                Recency.THIS_MONTH,
                Recency.EARLIER,
                Recency.NONE,
            ),
            Recencies.sections(list, now, zone).map { it.first },
        )
        // Not sorted by date (yet): still every header once, or the list crashes on a duplicate key.
        val mixed = list + show(7, at(8, 5)) + show(8, at(4, 7))
        val sections = Recencies.sections(mixed.reversed(), now, zone)
        assertEquals(Recency.entries, sections.map { it.first })
        assertEquals(listOf(7L, 1L), sections.first().second.map { it.id })
        assertEquals(listOf(4L), list.inCategory(null).filter { it.id == 4L }.map { it.id })
    }

    @Test
    fun aLeadOpensTheFirstSectionAndBusyDaysNoStorySitsAlone() {
        val page = Journal.page((1L..7L).map { row(it, at(8, 8) - it * 60_000L) }, JournalPeriod.WEEK, zone)
        val day = page.sections.single()
        val set = day.setting(first = true)
        assertEquals(1L, set.lead?.episodeId)
        assertEquals(listOf(2L, 3L), set.pair.map { it.episodeId })
        assertEquals(listOf(4L, 5L, 6L, 7L), set.briefs.map { it.episodeId })
        val two = day.copy(stories = day.stories.take(2)).setting(first = false)
        assertEquals(null, two.lead)
        assertEquals(2, two.pair.size)
        val one = day.copy(stories = day.stories.take(2)).setting(first = true)
        assertEquals(1L, one.lead?.episodeId)
        assertEquals(emptyList<JournalStory>(), one.pair)
        assertEquals(listOf(2L), one.briefs.map { it.episodeId })
    }
}
