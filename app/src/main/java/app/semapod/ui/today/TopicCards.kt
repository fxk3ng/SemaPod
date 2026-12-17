/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.sema.core.topics.ChapterRef
import app.semapod.ui.library.HEADLINE

/** S4-08c: what the library talks about; a topic opens its chapters, a chapter plays. */
@Composable
internal fun TopicsCard(state: TodayState, actions: TodayActions) {
    TodayCard(stringResource(R.string.today_topics)) {
        if (state.topics.isEmpty()) {
            Muted(stringResource(R.string.today_topics_empty))
            return@TodayCard
        }
        var open by rememberSaveable { mutableStateOf<String?>(null) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.topics.forEach { t ->
                FilterChip(
                    selected = t.label == open,
                    onClick = { open = t.label.takeIf { it != open } },
                    label = { Text("${t.label} (${t.chapters.size})") },
                )
            }
        }
        state.topics.firstOrNull { it.label == open }?.let { t ->
            Muted(pluralStringResource(R.plurals.today_topic_episodes, t.episodes, t.episodes))
            t.chapters.take(MAX_SHOWN).forEach { ChapterLine(it, state.shows[it.episodeId], actions) }
        }
    }
}

/** S4-08c: the subject of the chapter last listened to, elsewhere in the library. */
@Composable
internal fun ThreadCard(state: TodayState, actions: TodayActions) {
    TodayCard(stringResource(R.string.today_thread)) {
        val thread = state.thread
        if (thread == null) {
            Muted(stringResource(R.string.today_thread_empty))
            return@TodayCard
        }
        Muted(stringResource(R.string.today_thread_from, thread.from.title))
        thread.next.forEach { ChapterLine(it, state.shows[it.episodeId], actions) }
    }
}

@Composable
internal fun ChapterLine(chapter: ChapterRef, show: String?, actions: TodayActions) {
    Column(
        Modifier.fillMaxWidth().clickable(
            onClickLabel = stringResource(R.string.person_play_from),
            role = Role.Button,
        ) { actions.onPlayFrom(chapter.episodeId, chapter.startMs) }.padding(vertical = 6.dp),
    ) {
        Text(chapter.title, style = MaterialTheme.typography.titleSmall.merge(HEADLINE))
        show?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val MAX_SHOWN = 8
