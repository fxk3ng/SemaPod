/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
// The picture's layout, in 1080ths of its side.
@file:Suppress("MagicNumber")

package app.semapod.feature.clips.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation

/** The colours of an audiogram, from the app's theme. */
data class AudiogramLook(val background: Int, val text: Int, val muted: Int, val accent: Int, val idle: Int)

/** What an audiogram shows besides its waveform. */
class AudiogramScene(
    val title: String,
    val subtitle: String,
    val cover: Bitmap?,
    val look: AudiogramLook,
    val captions: List<Caption> = emptyList(),
)

/**
 * Draws a square audiogram (S4-04): cover and titles above, the clip's waveform with what was heard in the accent
 * colour, and the words being said. [draw] repaints only what changed since the last frame and says which rows.
 */
class AudiogramPainter(val side: Int, private val scene: AudiogramScene, private val levels: FloatArray) {
    private val u = side / 1080f
    private val look = scene.look
    val bitmap = createBitmap(side, side)
    private val canvas = Canvas(bitmap)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val margin = 72 * u
    private val wave = rows(400, 600)
    private val words = rows(650, 1040)
    private var shown: Caption? = null
    private var played = -1

    init {
        canvas.drawColor(look.background)
        val textLeft = scene.cover?.let { cover(it) } ?: margin
        heading(textLeft)
        waveform(0f)
    }

    /** The picture at [progress] (0–1) of the clip, [atMs] into it: the rows that are new. */
    fun draw(atMs: Long, progress: Float): List<IntRange> {
        val changed = mutableListOf<IntRange>()
        val edge = (progress * side).toInt()
        if (edge != played) {
            played = edge
            waveform(progress)
            changed += wave
        }
        val caption = scene.captions.lastOrNull { it.startMs <= atMs }?.takeIf { atMs < it.endMs }
        if (caption != shown) {
            shown = caption
            caption(caption)
            changed += words
        }
        return changed
    }

    private fun rows(from: Int, to: Int): IntRange {
        val first = (from * u).toInt() / 2 * 2
        return first until (to * u).toInt() / 2 * 2
    }

    /** The cover, cropped to a square with round corners; where the text beside it starts. */
    private fun cover(cover: Bitmap): Float {
        val size = 264 * u
        val to = RectF(margin, margin, margin + size, margin + size)
        val side = minOf(cover.width, cover.height)
        val left = (cover.width - side) / 2
        val top = (cover.height - side) / 2
        canvas.withClip(Path().apply { addRoundRect(to, 28 * u, 28 * u, Path.Direction.CW) }) {
            drawBitmap(cover, Rect(left, top, left + side, top + side), to, fill)
        }
        return to.right + 40 * u
    }

    private fun heading(left: Float) {
        val width = (side - margin - left).toInt()
        val title = text(scene.title, 50f, look.text, width, 3, bold = true)
        val subtitle = text(scene.subtitle, 34f, look.muted, width, 2)
        val gap = 12 * u
        val top = margin + (264 * u - title.height - gap - subtitle.height) / 2
        canvas.withTranslation(left, top) { title.draw(this) }
        canvas.withTranslation(left, top + title.height + gap) { subtitle.draw(this) }
    }

    private fun waveform(progress: Float) {
        clear(wave)
        val step = (side - 2 * margin) / levels.size
        val half = step * 0.32f
        val mid = (wave.first + wave.last) / 2f
        val most = (wave.last - wave.first) / 2f
        val edge = margin + (side - 2 * margin) * progress
        fun bars(color: Int) {
            fill.color = color
            levels.forEachIndexed { i, level ->
                val x = margin + step * (i + 0.5f)
                val h = (most * level).coerceAtLeast(half)
                canvas.drawRoundRect(x - half, mid - h, x + half, mid + h, half, half, fill)
            }
        }
        bars(look.idle)
        canvas.withClip(0f, wave.first.toFloat(), edge, wave.last + 1f) { bars(look.accent) }
    }

    private fun caption(caption: Caption?) {
        clear(words)
        if (caption == null) return
        val width = (side - 2 * margin).toInt()
        var top = words.first.toFloat()
        caption.speaker?.let {
            val name = text(it, 34f, look.accent, width, 1, bold = true)
            canvas.withTranslation(margin, top) { name.draw(this) }
            top += name.height + 10 * u
        }
        canvas.withTranslation(margin, top) { text(caption.text, 60f, look.text, width, 4, bold = true).draw(this) }
    }

    private fun clear(rows: IntRange) {
        fill.color = look.background
        canvas.drawRect(0f, rows.first.toFloat(), side.toFloat(), rows.last + 1f, fill)
    }

    private fun text(
        text: String,
        size: Float,
        color: Int,
        width: Int,
        lines: Int,
        bold: Boolean = false,
    ): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size * u
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
            .setIncludePad(false)
            .build()
    }
}
