/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.links

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import app.semapod.R
import app.semapod.feature.clips.ClipText
import app.semapod.notify.DeepLink
import app.semapod.sema.data.SemaPodDatabase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class EpisodeLinkViewModel @Inject constructor(private val db: SemaPodDatabase) : ViewModel() {
    suspend fun episode(guid: String): Long? = db.clipDao().episodeByGuid(guid)
}

/** What came of looking for a link's episode. */
internal sealed interface LinkAnswer {
    data object Missing : LinkAnswer

    data class Moment(val episodeId: Long, val startMs: Long) : LinkAnswer
}

/**
 * S4-05: a `semapod://` link's episode opens as a page. A link can come from anywhere and playing would move the
 * listener's place in the episode, so a moment in it is offered, not played.
 */
@Composable
internal fun EpisodeLink(
    link: DeepLink.Guid,
    onOpen: (Long) -> Unit,
    onPlay: (episodeId: Long, positionMs: Long) -> Unit,
    onDone: () -> Unit,
    viewModel: EpisodeLinkViewModel = hiltViewModel(),
) {
    var answer by remember(link) { mutableStateOf<LinkAnswer?>(null) }
    val open by rememberUpdatedState(onOpen)
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(link) {
        val id = viewModel.episode(link.guid)
        if (id != null) open(id)
        when {
            id == null -> answer = LinkAnswer.Missing
            link.startMs == null -> done()
            else -> answer = LinkAnswer.Moment(id, link.startMs)
        }
    }
    answer?.let { LinkDialog(it, onPlay, onDone) }
}

@Composable
internal fun LinkDialog(answer: LinkAnswer, onPlay: (Long, Long) -> Unit, onDone: () -> Unit) = when (answer) {
    LinkAnswer.Missing -> AlertDialog(
        onDismissRequest = onDone,
        text = { Text(stringResource(R.string.link_missing)) },
        confirmButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.action_close)) } },
    )

    is LinkAnswer.Moment -> AlertDialog(
        onDismissRequest = onDone,
        text = { Text(stringResource(R.string.link_moment, ClipText.clock(answer.startMs))) },
        confirmButton = {
            TextButton(
                onClick = {
                    onPlay(answer.episodeId, answer.startMs)
                    onDone()
                },
            ) { Text(stringResource(R.string.link_play)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.action_not_now)) } },
    )
}
