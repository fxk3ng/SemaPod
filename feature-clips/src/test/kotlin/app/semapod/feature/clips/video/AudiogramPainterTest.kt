/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.video

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AudiogramPainterTest {
    private val look = AudiogramLook(Color.BLACK, Color.WHITE, Color.LTGRAY, Color.RED, Color.DKGRAY)
    private val scene = AudiogramScene(
        title = "Warum Roggen mehr Wasser braucht als Weizen",
        subtitle = "Folge 12: Sauerteig · Backstube",
        cover = createBitmap(300, 200).apply { eraseColor(Color.rgb(180, 120, 60)) },
        look = look,
        captions = listOf(
            Caption(0, 2_000, "Roggen bindet über seine Pentosane deutlich mehr Wasser als Weizen.", "Anna"),
            Caption(3_000, 4_000, "Deshalb."),
        ),
    )
    private val painter = AudiogramPainter(1_080, scene, FloatArray(64) { 0.2f + 0.8f * (it % 7) / 6 })

    private fun count(rows: IntRange, color: Int): Int {
        val px = IntArray(1_080 * rows.count())
        painter.bitmap.getPixels(px, 0, 1_080, 0, rows.first, 1_080, rows.count())
        return px.count { it == color }
    }

    @Test
    fun onlyWhatChangesIsDrawnAgain() {
        val first = painter.draw(0, 0f)
        assertEquals(2, first.size)
        assertTrue("even rows, as 4:2:0 needs", first.all { it.first % 2 == 0 && it.count() % 2 == 0 })
        assertEquals(emptyList<IntRange>(), painter.draw(33, 0f))
        assertEquals("the waveform", listOf(first[0]), painter.draw(500, 0.5f))
        assertEquals("the caption goes", listOf(first[1]), painter.draw(2_500, 0.5f))
        assertEquals(0, count(first[1], Color.WHITE))
        painter.draw(3_500, 0.5f)
        assertTrue(count(first[1], Color.WHITE) > 100)
    }

    @Test
    fun whatWasHeardIsInTheAccentColour() {
        val wave = painter.draw(0, 0f)[0]
        assertEquals(0, count(wave, Color.RED))
        painter.draw(1_000, 0.5f)
        val half = count(wave, Color.RED)
        assertEquals(half.toDouble(), count(wave, Color.DKGRAY).toDouble(), half * 0.1)
        // To look at: feature-clips/build/audiogram.png.
        File("build/audiogram.png").outputStream().use { painter.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        painter.draw(4_000, 1f)
        assertEquals(0, count(wave, Color.DKGRAY))
    }

    @Test
    fun levelsFollowTheSound() {
        val levels = ClipLevels(4, 400)
        levels.add(ShortArray(100) { 1_000 })
        levels.add(ShortArray(300) { if (it < 100) 4_000 else 0 })
        assertEquals(listOf(0.25f, 1f, 0f, 0f), levels.bars().toList())
    }
}
