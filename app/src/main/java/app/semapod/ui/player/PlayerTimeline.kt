/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.ads.AdMark
import app.semapod.ui.library.formatDuration

/**
 * The episode as one bar (S1-21): chapters are segments with a small gap between them, ads are drawn inside the
 * track (skipped ones in the accent colour, marked-only ones muted), so where the episode is and what lies ahead
 * reads at a glance. Tap or drag anywhere to seek; the time labels follow the finger while dragging.
 */
@Composable
internal fun PlayerTimeline(
    positionMs: Long,
    durationMs: Long?,
    chapterStartsMs: List<Long>,
    adMarks: List<AdMark>,
    showRemaining: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = durationMs?.takeIf { it > 0 }
    val fraction = dragging ?: duration?.let { (positionMs.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
    val shownMs = if (duration != null && dragging != null) (fraction * duration).toLong() else positionMs
    val seek by rememberUpdatedState(onSeek)
    val thumb by animateDpAsState(if (dragging != null) THUMB_DRAGGING else THUMB, label = "thumb")
    val colors = TimelineColors(
        played = MaterialTheme.colorScheme.primary,
        rest = MaterialTheme.colorScheme.surfaceContainerHighest,
        gap = MaterialTheme.colorScheme.surface,
        skippedAd = MaterialTheme.colorScheme.tertiary.copy(alpha = SKIPPED_ALPHA),
        markedAd = MaterialTheme.colorScheme.outline,
    )
    Column(modifier) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(TOUCH_HEIGHT)
                .seekGestures(
                    label = stringResource(R.string.player_seek_bar),
                    fraction = fraction,
                    durationMs = duration,
                    onDrag = { dragging = it },
                    onSeek = { seek(it) },
                ),
        ) {
            val starts = duration?.let { d -> chapterStartsMs.map { it.toFloat() / d }.filter { it in 0.001f..0.999f } }
            drawTrack(fraction, starts.orEmpty(), colors)
            if (duration != null) drawAds(adMarks, duration, colors)
            drawCircle(colors.played, radius = thumb.toPx() / 2, center = Offset(size.width * fraction, center.y))
        }
        TimeLabels(shownMs, duration, showRemaining)
    }
}

/**
 * Tap to seek; drag to preview ([onDrag] with the fraction, null when the finger lifts) and seek on release.
 * TalkBack can set the position directly.
 */
private fun Modifier.seekGestures(
    label: String,
    fraction: Float,
    durationMs: Long?,
    onDrag: (Float?) -> Unit,
    onSeek: (Long) -> Unit,
): Modifier {
    if (durationMs == null) return semantics { contentDescription = label }
    var last = fraction
    return semantics {
        contentDescription = label
        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        setProgress { f ->
            onSeek((f.coerceIn(0f, 1f) * durationMs).toLong())
            true
        }
    }.pointerInput(durationMs) {
        detectTapGestures { o -> onSeek(((o.x / size.width).coerceIn(0f, 1f) * durationMs).toLong()) }
    }.pointerInput(durationMs) {
        detectHorizontalDragGestures(
            onDragStart = { o ->
                last = (o.x / size.width).coerceIn(0f, 1f)
                onDrag(last)
            },
            onDragEnd = {
                onSeek((last * durationMs).toLong())
                onDrag(null)
            },
            onDragCancel = { onDrag(null) },
        ) { change, _ ->
            last = (change.position.x / size.width).coerceIn(0f, 1f)
            onDrag(last)
        }
    }
}

/** Position on the left; time left or the length on the right. Tabular digits, so they don't jitter. */
@Composable
private fun TimeLabels(shownMs: Long, durationMs: Long?, showRemaining: Boolean) {
    Row(Modifier.fillMaxWidth()) {
        val digits = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TABULAR)
        Text(formatDuration(shownMs / MS_PER_S), style = digits)
        Spacer(Modifier.weight(1f))
        val right = durationMs?.let {
            if (showRemaining) {
                "−" + formatDuration((it - shownMs).coerceAtLeast(0) / MS_PER_S)
            } else {
                formatDuration(it / MS_PER_S)
            }
        }
        Text(right.orEmpty(), style = digits, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private class TimelineColors(
    val played: Color,
    val rest: Color,
    val gap: Color,
    val skippedAd: Color,
    val markedAd: Color,
)

/** Rounded track, played part in the accent; chapter starts cut a gap into it. */
private fun DrawScope.drawTrack(fraction: Float, chapterFractions: List<Float>, c: TimelineColors) {
    val h = TRACK.toPx()
    val top = center.y - h / 2
    val r = CornerRadius(h / 2)
    drawRoundRect(c.rest, Offset(0f, top), Size(size.width, h), r)
    drawRoundRect(c.played, Offset(0f, top), Size(size.width * fraction, h), r)
    val gap = GAP.toPx()
    chapterFractions.forEach { f -> drawRect(c.gap, Offset(size.width * f - gap / 2, top - 1), Size(gap, h + 2)) }
}

/** Ads over the track: skipped ones in the tertiary colour, marked-only ones muted. */
private fun DrawScope.drawAds(marks: List<AdMark>, durationMs: Long, c: TimelineColors) {
    val h = TRACK.toPx()
    val top = center.y - h / 2
    marks.forEach { m ->
        val x0 = size.width * (m.startMs.toFloat() / durationMs).coerceIn(0f, 1f)
        val x1 = size.width * (m.endMs.toFloat() / durationMs).coerceIn(0f, 1f)
        drawRoundRect(
            color = if (m.skip) c.skippedAd else c.markedAd.copy(alpha = MARKED_ALPHA),
            topLeft = Offset(x0, top),
            size = Size((x1 - x0).coerceAtLeast(MIN_AD_PX), h),
            cornerRadius = CornerRadius(h / 2),
        )
    }
}

/** Digits of equal width, so the times don't jitter while playing. */
private const val TABULAR = "tnum"
private const val MS_PER_S = 1_000L
private const val MIN_AD_PX = 4f
private const val MARKED_ALPHA = 0.7f
private const val SKIPPED_ALPHA = 0.85f
private val TOUCH_HEIGHT = 36.dp
private val TRACK = 8.dp
private val GAP = 3.dp
private val THUMB = 16.dp
private val THUMB_DRAGGING = 24.dp
