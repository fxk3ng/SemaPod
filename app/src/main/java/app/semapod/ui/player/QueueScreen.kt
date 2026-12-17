/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.sema.data.playback.QueuedEpisode
import app.semapod.ui.theme.SemaPodTheme

/** The queue as the player holds it; the first row is the current episode. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(
    queue: List<QueuedEpisode>,
    currentEpisodeId: Long?,
    actions: PlayerActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.player_queue)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        if (queue.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.player_queue_empty))
            }
            return@Scaffold
        }
        QueueList(queue, currentEpisodeId, actions, Modifier.padding(padding))
    }
}

@Preview(showBackground = true)
@Composable
private fun QueueScreenPreview() {
    SemaPodTheme {
        QueueScreen(
            listOf(
                QueuedEpisode(1, 0, "Ep. 12: Crossing the Col", "Ridge Talk", null, 3723),
                QueuedEpisode(2, 1, "Ep. 13: Hut to Hut", "Ridge Talk", null, 2950),
            ),
            currentEpisodeId = 1,
            actions = PlayerActions(),
            onBack = {},
        )
    }
}
