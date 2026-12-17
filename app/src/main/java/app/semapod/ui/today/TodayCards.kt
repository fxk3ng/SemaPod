/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.feature.clips.ClipText
import app.semapod.sema.data.playback.ClipRow
import app.semapod.ui.clips.ClipStart
import app.semapod.ui.common.ArtworkFill
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text
import app.semapod.ui.library.HEADLINE

// The cards that lead somewhere: chapters for today, people, clips. The measured ones are in ListeningCards.kt.

/** A rule, a small heading, and what is under it: the look of the person page and the Journal. */
@Composable
internal fun TodayCard(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = PAGE), Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text(
            title.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

@Composable
internal fun Muted(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
internal fun ChaptersCard(state: TodayState, actions: TodayActions) {
    TodayCard(stringResource(R.string.today_chapters)) {
        if (state.chapters.isEmpty()) {
            Muted(stringResource(R.string.today_chapters_empty))
            return@TodayCard
        }
        val total = humanDuration(state.chapters.sumOf { it.chapter.lengthMs }).text()
        Muted(
            state.usualMs?.let { stringResource(R.string.today_chapters_usual, total, humanDuration(it).text()) }
                ?: stringResource(R.string.today_chapters_total, total),
        )
        Strip(state.chapters, { "${it.chapter.episodeId}:${it.chapter.startMs}" }) { c ->
            Tile(
                image = c.imageUrl,
                title = c.chapter.title,
                detail = listOfNotNull(humanDuration(c.chapter.lengthMs).text(), c.podcastTitle).joinToString(" · "),
                action = stringResource(R.string.person_play_from),
            ) { actions.onPlayFrom(c.chapter.episodeId, c.chapter.startMs) }
        }
    }
}

@Composable
internal fun ClipsCard(clips: List<ClipRow>, actions: TodayActions) {
    TodayCard(stringResource(R.string.today_clips)) {
        if (clips.isEmpty()) {
            Muted(stringResource(R.string.clips_empty))
            return@TodayCard
        }
        Strip(clips, { it.clip.id }) { row ->
            val c = row.clip
            Tile(
                image = row.imageUrl,
                title = c.title,
                detail = listOfNotNull(ClipText.clock(c.endMs - c.startMs), row.podcastTitle).joinToString(" · "),
                action = stringResource(R.string.today_open_clip),
            ) { actions.onOpenClip(ClipStart(c.episodeId, c.startMs, c.endMs, keptId = c.id)) }
        }
    }
}

@Composable
internal fun PeopleCard(people: List<HeardPerson>, actions: TodayActions) {
    TodayCard(stringResource(R.string.today_people)) {
        if (people.isEmpty()) Muted(stringResource(R.string.today_people_empty))
        people.forEach { p ->
            val open = p.page?.let { page -> { actions.onOpenPerson(page, p.nameKey) } }
            Column(
                Modifier.fillMaxWidth()
                    .then(if (open != null) Modifier.clickable(role = Role.Button, onClick = open) else Modifier)
                    .padding(vertical = 6.dp),
            ) {
                Text(p.name, style = MaterialTheme.typography.titleMedium.merge(HEADLINE))
                Text(
                    pluralStringResource(
                        R.plurals.today_person_detail,
                        p.episodes,
                        p.episodes,
                        humanDuration(p.talkMs).text(),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun <T> Strip(rows: List<T>, key: (T) -> Any, tile: @Composable (T) -> Unit) = LazyRow(
    contentPadding = PaddingValues(end = PAGE),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) { items(rows, key = key) { tile(it) } }

@Composable
private fun Tile(image: String?, title: String, detail: String, action: String, onClick: () -> Unit) {
    Column(Modifier.width(TILE).clickable(onClickLabel = action, role = Role.Button, onClick = onClick)) {
        ArtworkFill(image)
        Text(
            title,
            style = MaterialTheme.typography.titleSmall.merge(HEADLINE),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            detail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val TILE = 148.dp
