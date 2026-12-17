/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.ui.player.ArtworkSize

/** How the full player looks: artwork size, time left or length, screen kept on. */
@Composable
fun PlayerLookSection(modifier: Modifier = Modifier, viewModel: PlayerLookViewModel = hiltViewModel()) {
    val look by viewModel.look.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        SectionHeader(stringResource(R.string.settings_player))
        ListItem(
            content = { Text(stringResource(R.string.settings_player_artwork)) },
            supportingContent = { Text(artworkLabel(look.artwork)) },
            modifier = Modifier.clickable { choosing = true },
        )
        SwitchRow(stringResource(R.string.settings_player_remaining), look.showRemaining) { on ->
            viewModel.update { it.copy(showRemaining = on) }
        }
        SwitchRow(stringResource(R.string.settings_player_screen_on), look.keepScreenOn) { on ->
            viewModel.update { it.copy(keepScreenOn = on) }
        }
    }
    if (choosing) {
        ChoiceDialog(
            stringResource(R.string.settings_player_artwork),
            ArtworkSize.entries,
            look.artwork,
            { artworkLabel(it) },
            { size -> viewModel.update { it.copy(artwork = size) } },
            { choosing = false },
        )
    }
}

@Composable
private fun artworkLabel(size: ArtworkSize): String = stringResource(
    when (size) {
        ArtworkSize.LARGE -> R.string.settings_player_artwork_large
        ArtworkSize.SMALL -> R.string.settings_player_artwork_small
        ArtworkSize.HIDDEN -> R.string.settings_player_artwork_hidden
    },
)
