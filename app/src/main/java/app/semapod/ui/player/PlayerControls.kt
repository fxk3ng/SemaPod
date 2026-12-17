/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import app.semapod.R
import app.semapod.player.playback.AdSkipMode
import app.semapod.player.playback.PlayerUiState
import app.semapod.player.playback.SleepTimer
import app.semapod.player.playback.VoiceMode
import app.semapod.sema.core.publisher.Chapter
import app.semapod.ui.common.LabeledIconButton

/**
 * Under the transport (S1-21): four labelled buttons instead of five chips and a text button. What's set shows
 * in the label ("1.20×", "12:30"), and a tinted circle marks what's on. Skip silence, even loudness and the ad
 * mode are set once and rarely changed, so they live in the Audio sheet.
 */
@Composable
internal fun PlayerControls(
    state: PlayerUiState,
    onSpeed: () -> Unit,
    onSleep: () -> Unit,
    onBookmark: () -> Unit,
    onAudio: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        LabeledIconButton(
            icon = R.drawable.ic_speed,
            label = stringResource(R.string.player_speed_value, state.speed),
            active = state.speed != 1f,
            onClick = onSpeed,
        )
        LabeledIconButton(
            icon = R.drawable.ic_bedtime,
            label = if (state.sleepTimer ==
                SleepTimer.Off
            ) {
                stringResource(R.string.player_sleep_short)
            } else {
                sleepLabel(state.sleepTimer)
            },
            active = state.sleepTimer != SleepTimer.Off,
            onClick = onSleep,
        )
        LabeledIconButton(
            icon = R.drawable.ic_bookmark,
            label = stringResource(R.string.player_bookmark_short),
            active = false,
            enabled = state.episodeId != null,
            onClick = onBookmark,
        )
        LabeledIconButton(
            icon = R.drawable.ic_tune,
            label = stringResource(R.string.player_audio),
            active =
            state.skipSilence || state.evenLoudness || state.enhanceSpeech ||
                state.voiceMode != VoiceMode.NATURAL || state.adSkipMode != AdSkipMode.MARK,
            onClick = onAudio,
        )
    }
}

/**
 * The chapter playing now, with buttons to the previous and next one (S1-21). "Previous" goes to the start of
 * this chapter first when more than a few seconds of it have played, like a music player's back button.
 */
@Composable
internal fun ChapterNavigator(chapters: List<Chapter>, positionMs: Long, onSeek: (Long) -> Unit) {
    val i = chapters.indexAt(positionMs) { it.startMs }
    if (i < 0) return
    val chapter = chapters[i]
    val title = chapter.title.ifBlank { stringResource(R.string.player_chapter_untitled, i + 1) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(onClick = { ChapterJump.previous(chapters, positionMs)?.let(onSeek) }) {
            Icon(painterResource(R.drawable.ic_skip_previous), stringResource(R.string.player_chapter_previous))
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.player_chapter_of, i + 1, chapters.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(enabled = i < chapters.lastIndex, onClick = { onSeek(chapters[i + 1].startMs) }) {
            Icon(painterResource(R.drawable.ic_skip_next), stringResource(R.string.player_chapter_next))
        }
    }
}
