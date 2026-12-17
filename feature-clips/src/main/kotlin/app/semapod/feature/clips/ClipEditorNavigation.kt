/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.semapod.sema.core.publisher.Chapter
import kotlin.math.roundToLong

/* Moving about the episode in the clip editor, and the fade lengths (S5-14c). */

/** Zoom out and in, and the shortcuts: a close-up of the start, the whole clip, a close-up of the end. */
@Composable
internal fun ZoomBar(state: ClipEditorState) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        FilledTonalIconButton(onClick = { state.zoom(1 / ZOOM_STEP) }) {
            Icon(painterResource(R.drawable.clip_ic_zoom_out), stringResource(R.string.clip_zoom_out))
        }
        FilledTonalIconButton(onClick = { state.zoom(ZOOM_STEP) }) {
            Icon(painterResource(R.drawable.clip_ic_zoom_in), stringResource(R.string.clip_zoom_in))
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { state.show(ClipView.START) }) { Text(stringResource(R.string.clip_view_start)) }
        TextButton(onClick = { state.show(ClipView.WHOLE) }) { Text(stringResource(R.string.clip_view_whole)) }
        TextButton(onClick = { state.show(ClipView.END) }) { Text(stringResource(R.string.clip_view_end)) }
    }
}

/**
 * The whole episode as a thin bar: chapters as ticks, the clip in colour, and a frame for what the waveform shows.
 * Dragging or tapping it moves the view there.
 */
@Composable
internal fun Overview(state: ClipEditorState, durationMs: Long, chapters: List<Chapter>) {
    val scheme = MaterialTheme.colorScheme
    val current by rememberUpdatedState(state)
    val description = stringResource(R.string.clip_overview)
    fun centre(x: Float, width: Int) {
        val ms = (x / width * durationMs).toLong()
        current.pan(ms - (current.window.startMs + current.window.endMs) / 2)
    }
    Spacer(
        Modifier
            .fillMaxWidth()
            .height(OVERVIEW.dp)
            .semantics { contentDescription = description }
            .pointerInput(durationMs) { detectTapGestures { centre(it.x, size.width) } }
            .pointerInput(durationMs) {
                detectDragGestures { change, _ ->
                    change.consume()
                    centre(change.position.x, size.width)
                }
            }
            .drawBehind {
                if (durationMs <= 0) return@drawBehind
                fun x(ms: Long) = ms.toFloat() / durationMs * size.width
                val mid = size.height / 2
                val track = TRACK.dp.toPx()
                drawRoundRect(
                    scheme.surfaceContainerHighest,
                    Offset(0f, mid - track / 2),
                    Size(size.width, track),
                    CornerRadius(track / 2),
                )
                chapters.drop(1).forEach {
                    val cx = x(it.startMs)
                    drawLine(scheme.outline, Offset(cx, mid - track), Offset(cx, mid + track), 1.dp.toPx())
                }
                val r = state.range
                drawRect(
                    scheme.primary,
                    Offset(x(r.startMs), mid - track / 2),
                    Size(maxOf(2f, x(r.endMs) - x(r.startMs)), track),
                )
                val w = state.window
                val left = x(w.startMs)
                val width = maxOf(MIN_FRAME.dp.toPx(), x(w.endMs) - left)
                val stroke = 2.dp.toPx()
                drawRoundRect(
                    scheme.onSurface,
                    Offset(left.coerceAtMost(size.width - width), stroke / 2),
                    Size(width, size.height - stroke),
                    CornerRadius(size.height * FRAME_ROUNDING),
                    style = Stroke(stroke),
                )
            },
    )
}

/** A fade's length to the tenth of a second, up to [ClipFades.MAX_MS]; 0 is off. */
@Composable
internal fun FadeDialog(title: String, initialMs: Long, onDismiss: () -> Unit, onConfirm: (Long) -> Unit) {
    var ms by remember { mutableLongStateOf(initialMs) }
    fun set(value: Long) {
        ms = (value / STEP_MS * STEP_MS).coerceIn(0, ClipFades.MAX_MS)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (ms ==
                        0L
                    ) {
                        stringResource(R.string.clip_fade_off)
                    } else {
                        stringResource(R.string.clip_fade_seconds, seconds(ms))
                    },
                    style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = TNUM),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Slider(
                    value = ms.toFloat(),
                    onValueChange = { set((it / STEP_MS).roundToLong() * STEP_MS) },
                    valueRange = 0f..ClipFades.MAX_MS.toFloat(),
                    modifier = Modifier.padding(top = 16.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { set(ms - STEP_MS) }) { Text(stringResource(R.string.clip_minus_tenth)) }
                    TextButton(onClick = { set(ms + STEP_MS) }) { Text(stringResource(R.string.clip_plus_tenth)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(ms) }) { Text(stringResource(R.string.clip_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.clip_cancel)) } },
    )
}

private const val ZOOM_STEP = 2.0
private const val OVERVIEW = 28
private const val TRACK = 6
private const val MIN_FRAME = 8
private const val FRAME_ROUNDING = 0.25f
private const val STEP_MS = 100L
