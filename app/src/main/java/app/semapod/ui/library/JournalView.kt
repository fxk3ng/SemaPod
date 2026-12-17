/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.semapod.R
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.ArtworkCover
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The Journal (S1-22): new episodes of the library as a magazine. Per day (per week for a month) a lead story with
 * a large picture, two stories side by side, then briefs; a teaser under each headline from the analysis or the
 * show notes. The period and a category filter sit under the masthead.
 */
@Composable
fun JournalView(
    page: JournalPage,
    layout: LibraryLayout,
    onLayout: (LibraryLayout) -> Unit,
    onOpenEpisode: (Long) -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
) {
    val category = layout.category?.takeIf { it in page.categories }
    val shown = remember(page, category) { page.only(category) }
    // S5-15: the masthead shrinks into a bar while the stories scroll, and stays there with the period.
    val collapse = rememberMastheadCollapse()
    Column(modifier.fillMaxSize().nestedScroll(collapse.connection)) {
        Masthead(shown.shownCount, layout.period, {
            onLayout(layout.copy(period = it))
        }, { collapse.fraction }, actions)
        Stories(page, shown, layout, onLayout, onOpenEpisode, header)
    }
}

@Composable
private fun Stories(
    page: JournalPage,
    shown: JournalPage,
    layout: LibraryLayout,
    onLayout: (LibraryLayout) -> Unit,
    onOpenEpisode: (Long) -> Unit,
    header: @Composable () -> Unit,
) {
    val category = layout.category?.takeIf { it in page.categories }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LIST_END)) {
        item(key = "continue") { header() }
        if (page.categories.size > 1) {
            item(key = "categories") {
                CategoryChips(page.categories, category, { onLayout(layout.copy(category = it)) })
            }
        }
        if (page.loaded && shown.sections.isEmpty()) {
            item(key = "empty") {
                Text(
                    stringResource(R.string.journal_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
        }
        shown.sections.forEachIndexed { i, section ->
            val set = section.setting(first = i == 0)
            item(key = "h${section.start}") { SectionHeader(section) }
            set.lead?.let { lead -> item(key = "s${lead.episodeId}") { LeadStory(lead, onOpenEpisode) } }
            if (set.pair.isNotEmpty()) {
                item(key = "p${set.pair.first().episodeId}") {
                    StoryPair(set.pair, onOpenEpisode)
                }
            }
            items(set.briefs, key = { "b${it.episodeId}" }) { BriefStory(it, onOpenEpisode) }
        }
    }
}

/** "All" and one chip per category; used by every library view. */
@Composable
fun CategoryChips(
    categories: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.category_all)) },
            )
        }
        items(categories) { c ->
            FilterChip(selected = c == selected, onClick = { onSelect(if (c == selected) null else c) }, label = {
                Text(c)
            })
        }
    }
}

@Composable
private fun SectionHeader(section: JournalSection) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp)) {
        Text(
            sectionLabel(section).uppercase(LocalConfiguration.current.locales[0]),
            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
        )
        HorizontalDivider(Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun LeadStory(story: JournalStory, onOpen: (Long) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable { onOpen(story.episodeId) }.padding(horizontal = 16.dp, vertical = 8.dp)
            .alpha(if (story.played) PLAYED_ALPHA else 1f),
    ) {
        ArtworkCover(story.imageUrl, LEAD_ASPECT)
        Kicker(story, Modifier.padding(top = 12.dp))
        Text(
            story.headline,
            style = MaterialTheme.typography.headlineSmall.merge(HEADLINE),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        story.teaser?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Meta(story)
    }
}

@Composable
private fun StoryPair(stories: List<JournalStory>, onOpen: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
        stories.forEach { story ->
            Column(
                Modifier.weight(1f).clickable { onOpen(story.episodeId) }.padding(8.dp)
                    .alpha(if (story.played) PLAYED_ALPHA else 1f),
            ) {
                ArtworkCover(story.imageUrl, CARD_ASPECT)
                Kicker(story, Modifier.padding(top = 8.dp))
                Text(
                    story.headline,
                    style = MaterialTheme.typography.titleMedium.merge(HEADLINE),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                story.teaser?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Meta(story)
            }
        }
    }
}

@Composable
private fun BriefStory(story: JournalStory, onOpen: (Long) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable { onOpen(story.episodeId) }.alpha(if (story.played) PLAYED_ALPHA else 1f),
    ) {
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Kicker(story)
                Text(
                    story.headline,
                    style = MaterialTheme.typography.titleSmall.merge(HEADLINE),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                story.teaser?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Meta(story)
            }
            Artwork(story.imageUrl, BRIEF_ART)
        }
    }
}

/** Show · category, above the headline. */
@Composable
private fun Kicker(story: JournalStory, modifier: Modifier = Modifier) {
    Text(
        listOfNotNull(story.show.takeIf { it.isNotBlank() }, story.category).joinToString(" · "),
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(bottom = 2.dp),
    )
}

/** Release time (and day, in a week's section), length, and whether the teaser is the analysis' summary. */
@Composable
private fun Meta(story: JournalStory) {
    val locale = LocalConfiguration.current.locales[0]
    val time = remember(story.pubDateMs, locale) {
        Instant.ofEpochMilli(story.pubDateMs).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("EEE HH:mm", locale))
    }
    val parts = listOfNotNull(
        time,
        story.durationS?.takeIf { it > 0 }?.let { humanDuration(it * MS_PER_S).text() },
        stringResource(R.string.journal_ai_summary).takeIf { story.analysed },
        stringResource(R.string.journal_played).takeIf { story.played },
    )
    Text(
        parts.joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun sectionLabel(section: JournalSection): String {
    val locale: Locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val thisWeek = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
    return when {
        section.byWeek && section.start == thisWeek -> stringResource(R.string.journal_this_week)

        section.byWeek && section.start == thisWeek.minusWeeks(1) -> stringResource(R.string.journal_last_week)

        section.byWeek -> stringResource(
            R.string.journal_week_of,
            section.start.format(DateTimeFormatter.ofPattern("d MMMM", locale)),
        )

        section.start == today -> stringResource(R.string.date_today)

        section.start == today.minusDays(1) -> stringResource(R.string.date_yesterday)

        else -> section.start.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", locale))
    }
}

/** Headlines and the masthead in a serif, as newspapers set them. */
internal val HEADLINE = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)

internal val PERIOD_LABELS = mapOf(
    JournalPeriod.DAY to R.string.journal_day,
    JournalPeriod.WEEK to R.string.journal_week,
    JournalPeriod.MONTH to R.string.journal_month,
)

private const val PLAYED_ALPHA = 0.55f
private const val LEAD_ASPECT = 1.6f
private const val CARD_ASPECT = 1f
private val BRIEF_ART = 72.dp
private const val MS_PER_S = 1_000L
