/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler

private const val SIZE = 400
private val SKIES = listOf(0xFF1F7A8C, 0xFFB5523B, 0xFF3B5BA5, 0xFF6B3FA0, 0xFF2E5E4E, 0xFFC9822B)

/** A sky, a sun and two ridges, different for every address. */
@OptIn(ExperimentalCoilApi::class)
internal val drawnCovers = AsyncImagePreviewHandler { request ->
    val seed = Math.floorMod(request.data.toString().last().code, SKIES.size)
    Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), seed) }.asImage()
}

private fun draw(canvas: Canvas, seed: Int) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.drawColor(SKIES[seed].toInt())
    paint.color = 0xFFFFE3B0.toInt()
    canvas.drawCircle(110f + seed * 40f, 130f, 48f, paint)
    ridge(canvas, paint.apply { color = 0x55FFFFFF }, floatArrayOf(250f, 190f - seed * 8, 260f, 170f, 280f))
    ridge(canvas, paint.apply { color = 0x66000000 }, floatArrayOf(330f, 270f, 310f + seed * 6, 240f, 320f))
}

private fun ridge(canvas: Canvas, paint: Paint, heights: FloatArray) {
    val step = SIZE / (heights.size - 1f)
    val path = Path().apply {
        moveTo(0f, SIZE.toFloat())
        heights.forEachIndexed { i, y -> lineTo(i * step, y) }
        lineTo(SIZE.toFloat(), SIZE.toFloat())
        close()
    }
    canvas.drawPath(path, paint)
}
