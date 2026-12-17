/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.semapod.R
import app.semapod.player.playback.AdSkipNotice
import app.semapod.player.playback.SpeakerFilter

/** "Skipped a 1:02 ad · Undo" after each jump; not for a jump that happened before the screen opened. */
@Composable
internal fun AdSkipNoticeEffect(notice: AdSkipNotice?, snackbar: SnackbarHostState, undo: () -> Unit) {
    val shownBefore = rememberSaveable { notice?.id ?: -1 }
    val currentUndo by rememberUpdatedState(undo)
    val resources = LocalResources.current
    LaunchedEffect(notice?.id) {
        val n = notice ?: return@LaunchedEffect
        if (n.id == shownBefore) return@LaunchedEffect
        val seconds = ((n.endMs - n.startMs) / 1_000).toInt()
        val result = snackbar.showSnackbar(
            message = resources.getString(R.string.player_ad_skipped, seconds / 60, seconds % 60),
            actionLabel = resources.getString(R.string.player_ad_skip_undo),
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) currentUndo()
    }
}

/** S3-04: "Only Anna Berg ✕" while the rest is jumped over; tapping plays everything again. */
@Composable
internal fun SpeakerFilterChip(filter: SpeakerFilter, onClear: () -> Unit) {
    InputChip(
        selected = true,
        onClick = onClear,
        label = {
            Text(
                filter.name?.let { stringResource(R.string.player_only, it) }
                    ?: stringResource(R.string.player_only_one),
            )
        },
        trailingIcon = { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.player_hear_all)) },
    )
}
