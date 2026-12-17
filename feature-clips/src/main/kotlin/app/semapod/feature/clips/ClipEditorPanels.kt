/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/* The clip editor's lower half (S5-14c): fine edges, format, and making the clip. */

/** One edge to the tenth of a second: its time, the words there, nudges and "to the player's position". */
@Composable
internal fun EdgeCard(state: ClipEditorState, edge: ClipEdge, words: String, playerPositionMs: Long?) {
    val label = if (edge == ClipEdge.START) R.string.clip_start else R.string.clip_end
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        ClipText.preciseClock(state.edge(edge)),
                        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = TNUM),
                    )
                }
                if (playerPositionMs != null) {
                    IconButton(onClick = { state.set(edge, playerPositionMs) }) {
                        Icon(painterResource(R.drawable.clip_ic_my_location), stringResource(R.string.clip_to_playhead))
                    }
                }
            }
            Nudges(state, edge)
            if (words.isNotEmpty()) {
                val format = if (edge == ClipEdge.START) R.string.clip_edge_start else R.string.clip_edge_end
                Text(
                    stringResource(format, words),
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp, end = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun Nudges(state: ClipEditorState, edge: ClipEdge) {
    Row(Modifier.padding(top = 6.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        NUDGES.forEach { (delta, text) ->
            FilledTonalButton(
                onClick = { state.nudge(edge, delta) },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) { Text(stringResource(text), maxLines = 1, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FormatChoice(
    cut: ClipCut,
    state: ClipEditorState,
    format: ClipFormat,
    mp3: Boolean,
    downloaded: Boolean,
    facts: ClipEdit.FileFacts?,
    captioned: Boolean,
    onDownload: () -> Unit,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.clip_format_label), style = MaterialTheme.typography.titleSmall)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ClipFormat.entries.forEachIndexed { i, f ->
                SegmentedButton(
                    selected = f == format,
                    onClick = { state.format = f },
                    shape = SegmentedButtonDefaults.itemShape(i, ClipFormat.entries.size),
                    enabled = f.possible(downloaded, cut.lengthMs),
                    icon = {},
                ) { Text(f.shownLabel(), maxLines = 1) }
            }
        }
        val hints = listOfNotNull(
            when (format) {
                ClipFormat.TEXT -> stringResource(R.string.clip_text_hint)

                ClipFormat.VIDEO ->
                    stringResource(if (captioned) R.string.clip_video_hint else R.string.clip_video_hint_silent)

                else -> ClipEdit.estimatedBytes(format, cut.lengthMs, facts, mp3Copied(mp3, cut))
                    ?.let { stringResource(R.string.clip_size, Formatter.formatShortFileSize(context, it)) }
            },
            when {
                format != ClipFormat.MP3 || !downloaded -> null

                mp3Copied(mp3, cut) -> stringResource(R.string.clip_mp3_copied)

                else -> stringResource(
                    R.string.clip_mp3_encoded,
                    "${Mp3Clips.bps(facts?.channels ?: 2) / BPS_PER_KBPS} kbit/s",
                )
            },
        )
        hints.forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!downloaded) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.clip_needs_download),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDownload) { Text(stringResource(R.string.clip_download)) }
            }
        }
    }
}

@Composable
private fun ClipFormat.shownLabel() = when (this) {
    ClipFormat.TEXT -> stringResource(R.string.clip_format_text)
    ClipFormat.VIDEO -> stringResource(R.string.clip_format_video)
    else -> label
}

/** Save and Share, always in reach at the bottom; a progress bar while the clip is made. */
@Composable
internal fun ExportBar(
    progress: Float?,
    folder: ClipFolder.Folder?,
    onSave: () -> Unit,
    onChangeFolder: () -> Unit,
    onShare: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (progress != null) {
                Text(stringResource(R.string.clip_making), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                )
                return@Column
            }
            folder?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.clip_saving_to, it.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onChangeFolder) { Text(stringResource(R.string.clip_folder_change)) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = onSave, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(painterResource(R.drawable.clip_ic_folder), null, Modifier.size(20.dp))
                    Text(stringResource(R.string.clip_save), Modifier.padding(start = 8.dp))
                }
                Button(onClick = onShare, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(painterResource(R.drawable.clip_ic_share), null, Modifier.size(20.dp))
                    Text(stringResource(R.string.clip_share), Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

private val NUDGES = listOf(
    -1_000L to R.string.clip_minus_1s,
    -100L to R.string.clip_minus_tenth,
    100L to R.string.clip_plus_tenth,
    1_000L to R.string.clip_plus_1s,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorTopBar(onBack: () -> Unit, onKeep: (() -> Unit)? = null) {
    TopAppBar(
        title = { Text(stringResource(R.string.clip_title)) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.clip_ic_back), stringResource(R.string.clip_back))
            }
        },
        actions = {
            if (onKeep != null) {
                IconButton(onClick = onKeep) {
                    Icon(painterResource(R.drawable.clip_ic_keep), stringResource(R.string.clip_keep))
                }
            }
        },
    )
}

private const val BPS_PER_KBPS = 1_000L
