/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.sema.core.publisher.PublisherExtras
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.ui.rememberBrowser

/**
 * S5-57: what the feed says about this episode besides its notes: passages the publisher picked
 * (`podcast:soundbite`; a tap plays from there) and the discussion (`podcast:socialInteract`; opens the browser).
 */
@Composable
internal fun PublisherPicks(row: EpisodeListRow, actions: EpisodeActions, modifier: Modifier = Modifier) {
    val e = row.episode
    val highlights = remember(e.highlightsJson) { PublisherExtras.highlights(e.highlightsJson).take(MAX_HIGHLIGHTS) }
    Column(modifier) {
        if (highlights.isNotEmpty()) {
            Text(
                stringResource(R.string.episode_highlights),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        highlights.forEach { h ->
            val span = EpisodeText.clock(h.startMs) + "–" + EpisodeText.clock(h.startMs + h.durationMs)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(onClickLabel = stringResource(R.string.player_play)) {
                        actions.playFrom(e.id, h.startMs)
                    },
            ) {
                Icon(painterResource(R.drawable.ic_play), contentDescription = null)
                Text(
                    listOfNotNull(h.title?.ifBlank { null }, span).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        e.commentsUrl?.let { url ->
            val open = rememberBrowser()
            TextButton(onClick = { open(url) }) { Text(stringResource(R.string.episode_comments)) }
        }
    }
}

private const val MAX_HIGHLIGHTS = 8
