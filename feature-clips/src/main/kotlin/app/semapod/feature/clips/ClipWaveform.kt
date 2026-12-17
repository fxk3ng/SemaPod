/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** What a drag on the waveform does, chosen where it starts (S5-14c). */
private enum class Grab { START, END, CLIP, VIEW }

/** What the waveform's gestures ask for. */
class WaveGestures(
    /** One edge dragged (live). */
    val onMove: (ClipEdge, Long) -> Unit,
    /** The whole clip dragged by a time (live). */
    val onShift: (Long) -> Unit,
    /** A drag of an edge (or of the whole clip: null) ended. */
    val onRelease: (ClipEdge?) -> Unit,
    /** The view moved by a time. */
    val onPan: (Long) -> Unit,
    /** Pinch: the view zoomed by a factor (> 1 closer) around a time. */
    val onZoom: (Double, Long) -> Unit,
)

/**
 * The waveform of [window] with the clip as a framed stretch between two handles (S5-14, drawn anew in S5-14b).
 *
 * [levels] are RMS levels per slice in dBFS (NaN: not decoded yet, drawn as a dot that fills in). Heights cover
 * [RANGE_DB] below the loudest slice in view, so syllables and pauses show at any recording level.
 *
 * Gestures (S5-14c): a drag that starts on a handle moves that edge, inside the clip moves the whole clip, outside
 * it pans the view; two fingers zoom. An edge held near the side keeps the view scrolling. Everything is drawn
 * inside the waveform's bounds: an edge out of view is out of sight, not drawn over the page.
 *
 * Drawing: the bars become one cached [Path] per change of [levels] or size; the clip, its handles and the playhead
 * are read in the draw phase only ([range], [playheadMs]), so a drag or a playing preview redraws without
 * recomposing or rebuilding the bars. The clip's colour is a clip of the same path, not a colour per bar.
 */
@Composable
fun ClipWaveform(
    levels: FloatArray,
    window: ClipRange,
    range: () -> ClipRange,
    playheadMs: () -> Long?,
    description: String,
    gestures: WaveGestures,
    modifier: Modifier = Modifier,
) {
    val colors = waveColors()
    Spacer(
        modifier
            .fillMaxWidth()
            .height(HEIGHT.dp)
            .semantics { contentDescription = description }
            .waveGestures(window, range, gestures)
            .drawWithCache {
                val bars = Bars(levels, size, this)
                onDrawBehind {
                    clipRect {
                        val r = range()
                        val ends = bars.x(r.startMs, window) to bars.x(r.endMs, window)
                        wave(bars, ends, colors)
                        frame(bars, ends, colors)
                        playheadMs()?.takeIf { it in window.startMs..window.endMs }?.let {
                            playhead(bars.x(it, window), colors.playhead)
                        }
                    }
                }
            },
    )
}

@Composable
private fun Modifier.waveGestures(window: ClipRange, range: () -> ClipRange, gestures: WaveGestures): Modifier {
    val haptics = LocalHapticFeedback.current
    val view by rememberUpdatedState(window)
    val clip by rememberUpdatedState(range)
    val g by rememberUpdatedState(gestures)
    return pointerInput(Unit) {
        val drag = WaveDrag(
            map = { WaveMap(size.width.toFloat(), HANDLE.dp.toPx(), TOUCH.dp.toPx(), view, clip()) },
            gestures = { g },
            haptic = { haptics.performHapticFeedback(it) },
        )
        coroutineScope {
            launch { drag.scrollWhileHeld() }
            val slop = viewConfiguration.touchSlop
            awaitEachGesture { with(drag) { track(slop) } }
        }
    }
}

/** Positions and times on the waveform for one moment of a gesture. */
private class WaveMap(val width: Float, val inset: Float, val reach: Float, val view: ClipRange, val clip: ClipRange) {
    private val inner = width - 2 * inset

    fun ms(x: Float) = view.startMs + ((x - inset) / inner * view.lengthMs).toLong()

    fun dms(dx: Float) = (dx / inner * view.lengthMs).toLong()

    fun x(ms: Long) = inset + (ms - view.startMs).toFloat() / view.lengthMs.coerceAtLeast(1) * inner

    /** What a touch at [at] takes: the nearer handle within reach, else the clip when inside it, else the view. */
    fun grab(at: Float): Grab {
        val toStart = abs(at - x(clip.startMs))
        val toEnd = abs(at - x(clip.endMs))
        return when {
            minOf(toStart, toEnd) <= reach -> if (toStart <= toEnd) Grab.START else Grab.END
            at > x(clip.startMs) && at < x(clip.endMs) -> Grab.CLIP
            else -> Grab.VIEW
        }
    }

    /** View scroll per frame for an edge held at [x]: none away from the sides. */
    fun push(x: Float): Float {
        val zone = inset + reach
        return when {
            x < zone -> -(zone - x) * PUSH_RATE
            x > width - zone -> (x - (width - zone)) * PUSH_RATE
            else -> 0f
        }
    }
}

/** One drag on the waveform at a time: what it grabbed, where the finger is, and the edge scrolling. */
private class WaveDrag(
    private val map: () -> WaveMap,
    private val gestures: () -> WaveGestures,
    private val haptic: (HapticFeedbackType) -> Unit,
) {
    private var held: ClipEdge? = null
    private var push = 0f
    private var lastX = 0f

    /** An edge held at a side: the view scrolls and the edge goes with it. */
    suspend fun scrollWhileHeld() {
        while (true) {
            delay(FRAME_MS)
            val edge = held
            if (edge != null && push != 0f) {
                val m = map()
                gestures().onPan(m.dms(push))
                gestures().onMove(edge, map().ms(lastX))
            }
        }
    }

    suspend fun AwaitPointerEventScope.track(slop: Float) {
        val down = awaitFirstDown(requireUnconsumed = false)
        val grab = map().grab(down.position.x)
        lastX = down.position.x
        var dragging = false
        var done = false
        while (!done) {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } >= 2) {
                pinch(event)
                dragging = false
                done = true
                continue
            }
            val change = event.changes.firstOrNull { it.id == down.id }?.takeIf { it.pressed }
            val moved = change?.let { it.position - down.position }
            when {
                change == null || moved == null -> done = true

                !dragging && moved.getDistance() < slop -> Unit

                !dragging && abs(moved.y) > abs(moved.x) -> done = true

                // a vertical drag scrolls the page
                else -> {
                    if (!dragging) haptic(HapticFeedbackType.GestureThresholdActivate)
                    dragging = true
                    change.consume()
                    step(grab, change.position.x)
                }
            }
        }
        finish(grab, dragging)
    }

    private fun step(grab: Grab, x: Float) {
        val m = map()
        when (grab) {
            Grab.START, Grab.END -> gestures().onMove(grab.edge()!!, m.ms(x))
            Grab.CLIP -> gestures().onShift(m.dms(x - lastX))
            Grab.VIEW -> gestures().onPan(-m.dms(x - lastX))
        }
        lastX = x
        held = grab.edge()
        push = if (held != null) m.push(x) else 0f
    }

    /** Two fingers: zoom around their middle until they lift. */
    private suspend fun AwaitPointerEventScope.pinch(first: PointerEvent) {
        var event = first
        while (event.changes.count { it.pressed } >= 2) {
            val zoom = event.calculateZoom()
            if (zoom != 1f) gestures().onZoom(zoom.toDouble(), map().ms(event.calculateCentroid().x))
            event.changes.forEach { it.consume() }
            event = awaitPointerEvent()
        }
    }

    private fun finish(grab: Grab, dragging: Boolean) {
        held = null
        push = 0f
        if (dragging && grab != Grab.VIEW) {
            gestures().onRelease(grab.edge())
            haptic(HapticFeedbackType.GestureEnd)
        }
    }
}

private fun Grab.edge() = when (this) {
    Grab.START -> ClipEdge.START
    Grab.END -> ClipEdge.END
    else -> null
}

@Composable
private fun waveColors(): WaveColors {
    val scheme = MaterialTheme.colorScheme
    return WaveColors(
        background = scheme.surfaceContainer,
        inside = scheme.primary,
        outside = scheme.onSurfaceVariant.copy(alpha = OUTSIDE_ALPHA),
        pending = scheme.outlineVariant,
        selection = scheme.primary.copy(alpha = SELECTION_ALPHA),
        handle = scheme.primary,
        grip = scheme.onPrimary,
        playhead = scheme.onSurface,
    )
}

private class WaveColors(
    val background: Color,
    val inside: Color,
    val outside: Color,
    val pending: Color,
    val selection: Color,
    val handle: Color,
    val grip: Color,
    val playhead: Color,
)

/** The bars of one level array at one size: decoded bars and placeholder dots, as two paths. */
private class Bars(levels: FloatArray, val size: Size, density: Density) {
    val inset = with(density) { HANDLE.dp.toPx() }
    val frame = with(density) { FRAME.dp.toPx() }
    val corner = with(density) { CORNER.dp.toPx() }
    val grip = with(density) { GRIP.dp.toPx() }
    val line = with(density) { LINE.dp.toPx() }
    val decoded = Path()
    val pending = Path()

    init {
        val width = size.width - 2 * inset
        val step = width / levels.size.coerceAtLeast(1)
        val bar = (step * BAR_FILL).coerceAtLeast(1f)
        val mid = size.height / 2
        val maxHalf = mid - frame - with(density) { BAR_MARGIN.dp.toPx() }
        val top = levels.filterNot { it.isNaN() }.maxOrNull() ?: 0f
        levels.forEachIndexed { i, db ->
            val cx = inset + (i + 0.5f) * step
            if (db.isNaN()) {
                pending.addRoundRect(round(cx, mid, bar / 2, bar))
            } else {
                val h = ((db - (top - RANGE_DB)) / RANGE_DB).coerceIn(MIN_BAR, 1f) * maxHalf
                decoded.addRoundRect(round(cx, mid, maxOf(h, bar / 2), bar))
            }
        }
    }

    fun x(ms: Long, window: ClipRange): Float =
        inset + (ms - window.startMs).toFloat() / window.lengthMs.coerceAtLeast(1) * (size.width - 2 * inset)

    private fun round(cx: Float, mid: Float, half: Float, width: Float) =
        RoundRect(cx - width / 2, mid - half, cx + width / 2, mid + half, CornerRadius(width / 2))
}

private fun DrawScope.wave(b: Bars, ends: Pair<Float, Float>, c: WaveColors) {
    val (sx, ex) = ends
    drawRoundRect(c.background, cornerRadius = CornerRadius(b.corner))
    drawRect(c.selection, Offset(sx, 0f), Size(ex - sx, size.height))
    clipRect(right = sx) { drawPath(b.decoded, c.outside) }
    clipRect(left = ex) { drawPath(b.decoded, c.outside) }
    clipRect(left = sx, right = ex) { drawPath(b.decoded, c.inside) }
    drawPath(b.pending, c.pending)
}

/** The clip's frame: a bar along top and bottom, and a handle with a grip outside each edge. */
private fun DrawScope.frame(b: Bars, ends: Pair<Float, Float>, c: WaveColors) {
    val (sx, ex) = ends
    drawRect(c.handle, Offset(sx, 0f), Size(ex - sx, b.frame))
    drawRect(c.handle, Offset(sx, size.height - b.frame), Size(ex - sx, b.frame))
    handle(b, sx - b.inset, sx, outerLeft = true, c)
    handle(b, ex, ex + b.inset, outerLeft = false, c)
}

private fun DrawScope.handle(b: Bars, left: Float, right: Float, outerLeft: Boolean, c: WaveColors) {
    val round = CornerRadius(b.corner)
    val shape = RoundRect(
        left = left,
        top = 0f,
        right = right,
        bottom = size.height,
        topLeftCornerRadius = if (outerLeft) round else CornerRadius.Zero,
        bottomLeftCornerRadius = if (outerLeft) round else CornerRadius.Zero,
        topRightCornerRadius = if (outerLeft) CornerRadius.Zero else round,
        bottomRightCornerRadius = if (outerLeft) CornerRadius.Zero else round,
    )
    drawPath(Path().apply { addRoundRect(shape) }, c.handle)
    val cx = (left + right) / 2
    val mid = size.height / 2
    drawLine(c.grip, Offset(cx, mid - b.grip / 2), Offset(cx, mid + b.grip / 2), b.line, StrokeCap.Round)
}

private fun DrawScope.playhead(x: Float, color: Color) {
    val w = PLAYHEAD.dp.toPx()
    drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = w)
    drawCircle(color, radius = w * 2, center = Offset(x, w * 2))
}

/** Slices the editor asks [WaveLevels] for: bars of about 3 px with gaps on a phone. */
const val WAVE_BUCKETS = 120
private const val HEIGHT = 112
private const val TOUCH = 24
private const val FRAME_MS = 16L

/** Edge scrolling: px of view per frame for each px the finger is inside the side zone. */
private const val PUSH_RATE = 0.25f
private const val CORNER = 12
private const val HANDLE = 14
private const val FRAME = 3
private const val GRIP = 18
private const val LINE = 2
private const val PLAYHEAD = 2
private const val BAR_MARGIN = 6
private const val RANGE_DB = 42f
private const val MIN_BAR = 0.03f
private const val BAR_FILL = 0.55f
private const val OUTSIDE_ALPHA = 0.35f
private const val SELECTION_ALPHA = 0.10f
