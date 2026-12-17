/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.feature.clips.ClipText
import app.semapod.sema.core.people.SpokenPart
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text
import app.semapod.ui.library.HEADLINE

/** S4-07: how much they speak here and in the library, about what, and in their own words; a tap plays it. */
internal fun LazyListScope.spoken(state: PersonPageState, onPlayFrom: (Long) -> Unit) {
    val part = state.spoken ?: return
    section("spoken", { stringResource(R.string.person_spoken) }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TalkTime(part, state.talk)
            part.topics.forEach { t ->
                Line(t.title, "${ClipText.clock(t.startMs)} · ${humanDuration(t.talkMs).text()}") {
                    onPlayFrom(t.startMs)
                }
            }
            part.quotes.forEach { q -> Quote(q.text, q.startMs) { onPlayFrom(q.startMs) } }
        }
    }
}

@Composable
private fun TalkTime(part: SpokenPart, talk: Map<Long, Long>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(
                R.string.person_talk_time,
                humanDuration(part.talkMs).text(),
                humanDuration(part.totalMs).text(),
            ),
            style = MaterialTheme.typography.bodyLarge,
        )
        LinearProgressIndicator(
            progress = { (part.talkMs.toFloat() / part.totalMs.coerceAtLeast(1)).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (talk.size > 1) {
            Text(
                pluralStringResource(
                    R.plurals.person_talk_library,
                    talk.size,
                    humanDuration(talk.values.sum()).text(),
                    talk.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Line(title: String, detail: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.person_play_from), onClick = onClick)
            .padding(vertical = 6.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall.merge(HEADLINE))
        Text(
            detail,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Quote(text: String, startMs: Long, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.person_play_from), onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(
            stringResource(R.string.person_quote, text),
            style = MaterialTheme.typography.bodyLarge,
            fontFamily = FontFamily.Serif,
            fontStyle = FontStyle.Italic,
        )
        Text(
            ClipText.clock(startMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
