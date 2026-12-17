/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

/**
 * When somebody listens: a row per day, a column per hour, darker for more. One hue from the surface to the
 * theme's primary colour. [description] says it in words for a screen reader; a tap picks an hour.
 */
@Composable
fun RhythmGrid(
    /** `rows[day][hour]` in milliseconds, in the order shown. */
    rows: List<List<Long>>,
    days: List<String>,
    hours: List<String>,
    description: String,
    picked: Pair<Int, Int>?,
    onPick: (Pair<Int, Int>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    val full = MaterialTheme.colorScheme.primary
    val ring = MaterialTheme.colorScheme.onSurface
    val max = rows.maxOfOrNull { it.max() } ?: 0L
    val pick by rememberUpdatedState(onPick)
    // The labels grow with the phone's font size, and the rows with them.
    val line = with(LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp() }
    val rowHeight = maxOf(ROW, line)
    val labels = LABELS * maxOf(1f, LocalDensity.current.fontScale)
    Column(modifier.clearAndSetSemantics { contentDescription = description }) {
        Row {
            Column(Modifier.width(labels).height(rowHeight * rows.size)) {
                days.forEach { Axis(it, Modifier.height(rowHeight)) }
            }
            Canvas(
                Modifier.weight(1f).height(rowHeight * rows.size).pointerInput(rows.size) {
                    detectTapGestures { at ->
                        val day = (at.y / (size.height / rows.size.toFloat())).toInt().coerceIn(rows.indices)
                        val hour = (at.x / (size.width / HOURS.toFloat())).toInt().coerceIn(0, HOURS - 1)
                        pick(day to hour)
                    }
                },
            ) {
                val cell = Size(size.width / HOURS, size.height / rows.size)
                val gap = GAP.toPx()
                val inner = Size(cell.width - gap, cell.height - gap)
                val corner = CornerRadius(CORNER.toPx())
                rows.forEachIndexed { d, row ->
                    row.forEachIndexed { h, ms ->
                        val at = Offset(h * cell.width + gap / 2, d * cell.height + gap / 2)
                        drawRoundRect(shade(ms, max, empty, full), at, inner, corner)
                        if (picked == d to h) drawRoundRect(ring, at, inner, corner, style = Stroke(RING.toPx()))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = labels, top = 4.dp), Arrangement.Start) {
            hours.forEach { Axis(it, Modifier.weight(1f), maxLines = 2) }
        }
    }
}

/** Any listening at all is told apart from none; the rest is even steps up to the most. */
internal fun shade(ms: Long, max: Long, empty: Color, full: Color): Color =
    if (ms <= 0 || max <= 0) empty else lerp(empty, full, LEAST + (1 - LEAST) * ms / max)

@Composable
private fun Axis(text: String, modifier: Modifier = Modifier, maxLines: Int = 1) {
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
    )
}

private const val HOURS = 24
private const val LEAST = 0.22f
private val LABELS = 32.dp
private val ROW = 18.dp
private val GAP = 2.dp
private val RING = 1.5.dp
private val CORNER = 3.dp
