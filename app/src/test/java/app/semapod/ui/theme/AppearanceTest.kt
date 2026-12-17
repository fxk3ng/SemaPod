/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test
    fun theModeDecidesUnlessItFollowsThePhone() {
        assertTrue(Appearance(ThemeMode.SYSTEM).dark(systemDark = true))
        assertFalse(Appearance(ThemeMode.SYSTEM).dark(systemDark = false))
        assertTrue(Appearance(ThemeMode.DARK).dark(systemDark = false))
        assertFalse(Appearance(ThemeMode.LIGHT).dark(systemDark = true))
    }

    @Test
    fun pureBlackBlackensTheBackgroundsAndKeepsTheContainers() {
        val dark = darkColorScheme()
        val black = dark.pureBlack()
        assertEquals(Color.Black, black.background)
        assertEquals(Color.Black, black.surface)
        assertEquals(dark.surfaceContainer, black.surfaceContainer)
        assertNotEquals(Color.Black, black.surfaceContainerHigh)
        assertEquals(dark.primary, black.primary)
    }

    @Test
    fun changingOneColourMakesThePaletteTheListenersOwn() {
        val start = Appearance(look = AppTheme.STUDIO.look.copy(palette = Palette.GRAPHITE))
        val red = Color(0xFFB00020)
        val main = start.withColor(SeedRole.MAIN, red, Palette.GRAPHITE.seeds!!)
        assertEquals(Palette.OWN, main.look.palette)
        assertEquals(Palette.GRAPHITE.seeds!!.copy(main = red), main.own)
        assertEquals(Surfaces.NEUTRAL, main.look.surfaces)
        // On neutral surfaces a background colour would not show.
        assertEquals(Surfaces.COLORFUL, main.withColor(SeedRole.BACKGROUND, red, main.own).look.surfaces)
    }

    @Test
    fun aThemeIsItselfUntilSomethingInItChanges() {
        AppTheme.entries.forEach { assertEquals(it, AppTheme.of(it.look)) }
        assertEquals(AppTheme.CLASSIC, AppTheme.of(Appearance().look))
        assertEquals(null, AppTheme.of(AppTheme.POP.look.copy(corners = Corners.SQUARE)))
    }
}
