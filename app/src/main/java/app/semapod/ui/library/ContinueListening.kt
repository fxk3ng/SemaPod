/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.ui.common.ArtworkFill
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text

/** S1-26: which started episodes the Library offers to continue. */
object ContinueListening {
    const val LIMIT = 12

    /**
     * [inProgress] comes most recently played first; the episode in the player is left out (the mini player shows
     * it), and only the [limit] most recent stay.
     */
    fun pick(inProgress: List<EpisodeListRow>, playing: Long?, limit: Int = LIMIT): List<EpisodeListRow> =
        inProgress.filter { it.inProgress && it.episode.id != playing }.take(limit)
}

/**
 * "Continue listening" (S1-26): the recently played, unfinished episodes as a row of covers at the top of the
 * Library. A tap resumes where it stopped; a long press opens the episode.
 */
@Composable
fun ContinueListeningRow(
    rows: List<EpisodeListRow>,
    onResume: (Long) -> Unit,
    onOpen: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) return
    Column(modifier.padding(top = 8.dp, bottom = 4.dp)) {
        Text(
            stringResource(R.string.library_continue),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(rows, key = { it.episode.id }) { row -> Card(row, onResume, onOpen) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Card(row: EpisodeListRow, onResume: (Long) -> Unit, onOpen: (Long) -> Unit) {
    val e = row.episode
    val left = row.durationMs?.let { d -> humanDuration(d - (row.positionMs ?: 0)).text() }
    Column(
        Modifier
            .width(CARD)
            .combinedClickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.episode_resume),
                onLongClickLabel = stringResource(R.string.library_continue_open),
                onLongClick = { onOpen(e.id) },
            ) { onResume(e.id) },
    ) {
        ArtworkFill(e.imageUrl ?: row.podcastImageUrl)
        LinearProgressIndicator(
            progress = { row.progress ?: 0f },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            drawStopIndicator = {},
        )
        Text(
            e.title.orEmpty(),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            listOfNotNull(
                row.podcastTitle,
                left?.let {
                    stringResource(R.string.duration_left, it)
                },
            ).joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val CARD = 132.dp
