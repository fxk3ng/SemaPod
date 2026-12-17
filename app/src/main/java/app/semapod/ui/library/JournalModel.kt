/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import app.semapod.sema.core.journal.PodcastCategories
import app.semapod.sema.core.journal.Teaser
import app.semapod.sema.data.library.JournalRow
import app.semapod.sema.data.library.PodcastWithCount
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** One new episode, as the Journal prints it (S1-22). */
data class JournalStory(
    val episodeId: Long,
    val podcastId: Long,
    val headline: String,
    val show: String,
    val category: String?,
    val teaser: String?,
    /** The teaser comes from the analysis, not the show notes. */
    val analysed: Boolean,
    val imageUrl: String?,
    val pubDateMs: Long,
    val durationS: Long?,
    val played: Boolean,
)

/** Stories of one day (Day and Week) or one week (Month); [start] is that day, or the week's Monday. */
data class JournalSection(val start: LocalDate, val byWeek: Boolean, val stories: List<JournalStory>) {
    /**
     * How the section is set: a lead with a large picture (the first section, or any with [LEAD_FROM] stories or
     * more), then two side by side when two are left, then briefs. A lone story never sits half a row.
     */
    fun setting(first: Boolean): Setting {
        val lead = stories.firstOrNull()?.takeIf { first || stories.size >= LEAD_FROM }
        val rest = if (lead == null) stories else stories.drop(1)
        val pair = if (rest.size >= 2) rest.take(2) else emptyList()
        return Setting(lead, pair, rest.drop(pair.size))
    }

    data class Setting(val lead: JournalStory?, val pair: List<JournalStory>, val briefs: List<JournalStory>)

    private companion object {
        const val LEAD_FROM = 3
    }
}

data class JournalPage(
    val period: JournalPeriod = JournalPeriod.WEEK,
    val sections: List<JournalSection> = emptyList(),
    /** Categories of this period's stories, most stories first. */
    val categories: List<String> = emptyList(),
    val loaded: Boolean = false,
    /** S5-22: every episode of the period, also those past [Journal.LIMIT]; null when filtered or not known. */
    val total: Int? = null,
) {
    val count: Int get() = sections.sumOf { it.stories.size }

    /** What the masthead says: all of the period's episodes, or the filtered stories. */
    val shownCount: Int get() = total ?: count

    /** Only [category]'s stories (null = all); sections left empty are dropped. */
    fun only(category: String?): JournalPage = if (category == null) {
        this
    } else {
        copy(
            total = null,
            sections = sections.map { s -> s.copy(stories = s.stories.filter { it.category == category }) }
                .filter { it.stories.isNotEmpty() },
        )
    }
}

object Journal {
    const val LIMIT = 300
    private const val WEEK_DAYS = 7L
    private const val MONTH_DAYS = 30L
    private const val DAY_MS = 86_400_000L

    /** Day: the last 24 hours. Week and Month: whole calendar days, today and the 6 (29) before it. */
    fun since(period: JournalPeriod, nowMs: Long, zone: ZoneId): Long {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when (period) {
            JournalPeriod.DAY -> nowMs - DAY_MS
            JournalPeriod.WEEK -> today.minusDays(WEEK_DAYS - 1).atStartOfDay(zone).toInstant().toEpochMilli()
            JournalPeriod.MONTH -> today.minusDays(MONTH_DAYS - 1).atStartOfDay(zone).toInstant().toEpochMilli()
        }
    }

    fun page(rows: List<JournalRow>, period: JournalPeriod, zone: ZoneId): JournalPage {
        val stories = rows.map(::story)
        val byWeek = period == JournalPeriod.MONTH
        val sections = stories.groupBy { s ->
            val day = Instant.ofEpochMilli(s.pubDateMs).atZone(zone).toLocalDate()
            if (byWeek) day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) else day
        }.map { (start, list) -> JournalSection(start, byWeek, list) }.sortedByDescending { it.start }
        val categories = stories.mapNotNull { it.category }.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
        return JournalPage(period, sections, categories, loaded = true)
    }

    internal fun story(r: JournalRow): JournalStory {
        // The plain description is often a cut-off copy of the HTML one; the longer one says more.
        val notes = listOfNotNull(r.summary, r.contentHtml).maxByOrNull { it.length }
        val teaser = Teaser.of(r.title, r.aiSummary, r.aiTldr, notes)
        return JournalStory(
            episodeId = r.episodeId,
            podcastId = r.podcastId,
            headline = r.title?.trim().orEmpty(),
            show = r.podcastTitle.orEmpty(),
            category = PodcastCategories.main(r.categories),
            teaser = teaser?.text,
            analysed = teaser?.fromAnalysis == true,
            imageUrl = r.imageUrl ?: r.podcastImageUrl,
            pubDateMs = r.pubDateMs,
            durationS = r.durationS,
            played = r.completed == true,
        )
    }
}

/** The list view's date headers (S1-22): when a show's newest episode came out. */
enum class Recency { TODAY, YESTERDAY, THIS_WEEK, THIS_MONTH, EARLIER, NONE }

object Recencies {
    private const val WEEK = 7L
    private const val MONTH = 30L

    fun of(newestMs: Long?, nowMs: Long, zone: ZoneId): Recency {
        if (newestMs == null) return Recency.NONE
        val days = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toEpochDay() -
            Instant.ofEpochMilli(newestMs).atZone(zone).toLocalDate().toEpochDay()
        return when {
            days <= 0 -> Recency.TODAY
            days == 1L -> Recency.YESTERDAY
            days < WEEK -> Recency.THIS_WEEK
            days < MONTH -> Recency.THIS_MONTH
            else -> Recency.EARLIER
        }
    }

    /**
     * One section per recency, newest first. Also for a list in another order: right after switching the sort, the
     * old order still shows for a moment, and a header twice in it crashed the list (its key must be unique).
     */
    fun sections(
        podcasts: List<PodcastWithCount>,
        nowMs: Long,
        zone: ZoneId,
    ): List<Pair<Recency, List<PodcastWithCount>>> =
        podcasts.groupBy { of(it.newestEpisodeMs, nowMs, zone) }.toList().sortedBy { it.first }
}

/** Shows filed under [category] (null = all). */
fun List<PodcastWithCount>.inCategory(category: String?): List<PodcastWithCount> =
    if (category == null) this else filter { PodcastCategories.main(it.categories) == category }

/** The categories of the library's shows, most shows first. */
fun List<PodcastWithCount>.categories(): List<String> = mapNotNull { PodcastCategories.main(it.categories) }
    .groupingBy { it }.eachCount().entries
    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
    .map { it.key }
