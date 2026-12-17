/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** S5-32: every palette stays readable (WCAG 2.2), in light and dark, on every surface, also the listener's own. */
class PalettesTest {
    private val awkward = mapOf(
        "yellow" to Seeds.of(0xFFFFEE00, 0xFFFFEE00, 0xFFFFEE00, 0xFFFFEE00),
        "pale" to Seeds.of(0xFFFDFDFD, 0xFFF0F0FF, 0xFFFFF0F0, 0xFFFFFFFF),
        "black" to Seeds.of(0xFF000000, 0xFF000000, 0xFF000000, 0xFF000000),
        "neon" to Seeds.of(0xFF00FF00, 0xFF0000FF, 0xFFFF00FF, 0xFF00FFFF),
    )
    private val all = Palette.entries.mapNotNull { p -> p.seeds?.let { p.name to it } } + awkward.toList()

    @Test
    fun textAndIconsReachTheirContrastInEveryPalette() {
        val looks = listOf(false, true).flatMap { high -> Surfaces.entries.map { it to high } }
        for ((name, seeds) in all) {
            for ((s, high) in looks) {
                val light = colorScheme(seeds, dark = false, s, high)
                val dark = colorScheme(seeds, dark = true, s, high)
                val min = if (high) 7.0 else 4.5
                check("$name light $s high=$high", light, min)
                check("$name dark $s high=$high", dark, min)
                check("$name black $s high=$high", dark.pureBlack(), min)
            }
        }
    }

    private fun check(where: String, c: ColorScheme, text: Double) {
        val surfaces = listOf(
            c.background, c.surface, c.surfaceDim, c.surfaceBright, c.surfaceContainerLowest, c.surfaceContainerLow,
            c.surfaceContainer, c.surfaceContainerHigh, c.surfaceContainerHighest,
        )
        val onSurfaces = listOf(c.onSurface, c.onBackground, c.onSurfaceVariant)
        val pairs = surfaces.flatMap { s -> onSurfaces.map { it to s } } + listOf(
            c.onPrimary to c.primary, c.onSecondary to c.secondary, c.onTertiary to c.tertiary, c.onError to c.error,
            c.onPrimaryContainer to c.primaryContainer, c.onSecondaryContainer to c.secondaryContainer,
            c.onTertiaryContainer to c.tertiaryContainer, c.onErrorContainer to c.errorContainer,
            c.inverseOnSurface to c.inverseSurface, c.onSurfaceVariant to c.surfaceVariant,
            c.onPrimaryFixed to c.primaryFixed, c.primary to c.surface, c.primary to c.surfaceContainer,
        )
        for ((fg, bg) in pairs) assertContrast(where, fg, bg, text)
        // Links, headings and icons in the theme's colours, on the strongest card too; outlines of controls.
        for (fg in listOf(
            c.primary,
            c.secondary,
            c.tertiary,
            c.error,
        )) {
            assertContrast(where, fg, c.surfaceContainerHighest, 4.5)
        }
        assertContrast("$where outline", c.outline, c.surface, 3.0)
    }

    private fun assertContrast(where: String, fg: Color, bg: Color, min: Double) {
        val ratio = Hue.contrast(fg, bg)
        // 8 bits per channel: a hair below the exact tones' contrast is possible.
        assertTrue("$where: $ratio < $min for ${fg.hex()} on ${bg.hex()}", ratio >= min - 0.05)
    }

    @Test
    fun aToneIsThatLightInEveryHueAndKeepsTheHue() {
        for (degrees in 0 until 360 step 15) {
            for (tone in listOf(10, 40, 80, 98)) {
                val c = Hue(degrees.toDouble(), 0.12).tone(tone)
                val y = if (tone > 8) Math.pow((tone + 16) / 116.0, 3.0) else tone / 903.3
                assertEquals("$degrees° at $tone", y, c.luminance().toDouble(), 0.006)
            }
        }
        for (degrees in 0 until 360 step 15) {
            val back = Hue.of(Hue(degrees.toDouble(), 0.12).tone(60)).degrees
            val off = abs(back - degrees).let { minOf(it, 360 - it) }
            assertTrue("$degrees° came back as $back°", off < 3)
        }
        assertEquals(Color.White, Hue(200.0, 0.2).tone(100))
        assertEquals(Color.Black, Hue(200.0, 0.2).tone(0))
    }

    @Test
    fun vividKeepsTheStrengthAndHexRoundTrips() {
        val yellow = Hue.of(Color(0xFFFFDD00))
        assertTrue(Hue.of(yellow.vivid()).chroma > 0.15) // at a middle tone yellow is a dull olive
        assertEquals("#0B6E99", Color(0xFF0B6E99).hex())
        assertEquals(Color(0xFF0B6E99), parseHex(" 0b6e99"))
        listOf("", "#12345", "#12345G", "#1234567").forEach { assertNull(it, parseHex(it)) }
    }
}
