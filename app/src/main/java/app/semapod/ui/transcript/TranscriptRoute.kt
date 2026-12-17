/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.transcript

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.feature.transcript.SpeakerFocusControl
import app.semapod.feature.transcript.TranscriptData
import app.semapod.feature.transcript.TranscriptScreen

@Composable
fun TranscriptRoute(
    episodeId: Long,
    positionMs: Long,
    durationMs: Long?,
    onSeek: (Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onClip: ((startMs: Long, endMs: Long) -> Unit)? = null,
    viewModel: TranscriptViewModel = hiltViewModel(),
) {
    val data by remember(episodeId) { viewModel.data(episodeId) }.collectAsStateWithLifecycle(TranscriptData())
    val focused by viewModel.focused.collectAsStateWithLifecycle()
    TranscriptScreen(
        data = data,
        positionMs = positionMs,
        onSeek = onSeek,
        onChaptersChange = { viewModel.saveChapters(episodeId, it) },
        onBack = onBack,
        modifier = modifier,
        durationMs = durationMs,
        onSpeakerEdit = { speakerId, edit -> viewModel.editSpeaker(episodeId, speakerId, edit) },
        focus = SpeakerFocusControl(focused?.takeIf { it.episodeId == episodeId }?.speakerIds.orEmpty()) {
            viewModel.focus(episodeId, data.lines, it)
        },
        onClip = onClip,
    )
}
