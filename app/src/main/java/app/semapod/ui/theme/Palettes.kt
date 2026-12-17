/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber") // Material's tone per role, a table

package app.semapod.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/** The colours a palette is made of. Only their hue and chroma count: the roles' tones are fixed ([colorScheme]). */
data class Seeds(val main: Color, val second: Color, val accent: Color, val background: Color) {
    operator fun get(role: SeedRole): Color = when (role) {
        SeedRole.MAIN -> main
        SeedRole.SECOND -> second
        SeedRole.ACCENT -> accent
        SeedRole.BACKGROUND -> background
    }

    fun with(role: SeedRole, color: Color): Seeds = when (role) {
        SeedRole.MAIN -> copy(main = color)
        SeedRole.SECOND -> copy(second = color)
        SeedRole.ACCENT -> copy(accent = color)
        SeedRole.BACKGROUND -> copy(background = color)
    }

    companion object {
        fun of(main: Long, second: Long, accent: Long, background: Long) =
            Seeds(Color(main), Color(second), Color(accent), Color(background))
    }
}

/** What each colour is for: Material's primary, secondary, tertiary and neutral. */
enum class SeedRole { MAIN, SECOND, ACCENT, BACKGROUND }

/** S5-32: ready-made colour palettes. [seeds] null: from somewhere else (the wallpaper, or the listener). */
enum class Palette(val seeds: Seeds?) {
    /** Material You: what the phone makes of its wallpaper. */
    WALLPAPER(null),
    OCEAN(Seeds.of(0xFF0B6E99, 0xFF4F7C8A, 0xFF7A6FB0, 0xFF6B8A96)),
    FJORD(Seeds.of(0xFF2A5D9F, 0xFF5E7390, 0xFF2F8C8C, 0xFF77839A)),
    MINT(Seeds.of(0xFF00796B, 0xFF4F7F78, 0xFF5B6FB5, 0xFF748A86)),
    FOREST(Seeds.of(0xFF2F6B3C, 0xFF6B7F4E, 0xFFB0713C, 0xFF8A8B70)),
    AMBER(Seeds.of(0xFFA66A00, 0xFF7F6B45, 0xFF4F7A5A, 0xFF8F8672)),
    COPPER(Seeds.of(0xFF9C4A1F, 0xFF86654F, 0xFF5A7350, 0xFF92807A)),
    SUNSET(Seeds.of(0xFFC8452B, 0xFFB5734A, 0xFF8A4F8F, 0xFF9A7F74)),
    BURGUNDY(Seeds.of(0xFF7A1F2B, 0xFF7C5A50, 0xFF3F5F6F, 0xFF9A8B70)),
    ROSE(Seeds.of(0xFFB83266, 0xFF9A6577, 0xFFA8703A, 0xFF97808A)),
    POP(Seeds.of(0xFFD6127F, 0xFF7A3CF0, 0xFFE0A100, 0xFFA77FB0)),
    LAVENDER(Seeds.of(0xFF6A54C4, 0xFF75709A, 0xFFB55A88, 0xFF86829A)),
    PHOSPHOR(Seeds.of(0xFF1F9D3A, 0xFF5E8A5E, 0xFFB08A1E, 0xFF5F7F64)),
    GRAPHITE(Seeds.of(0xFF4A5058, 0xFF6A7078, 0xFFB07A1E, 0xFF7D8084)),

    /** The listener's own colours. */
    OWN(null),
}

/** How much colour the backgrounds, cards and bars carry. */
enum class Surfaces(val background: Double, val variant: Double) {
    /** White, black and grey. */
    NEUTRAL(0.0, 0.0),

    /** A hint of the background colour, like Material 3. */
    TINTED(0.007, 0.015),

    /** Clearly coloured. */
    COLORFUL(0.022, 0.035),
}

/**
 * A Material 3 colour scheme from [seeds], with Material's own tone for every role, so that text keeps at least
 * 4.5:1 on everything it is meant for, whatever the colours. [highContrast]: 7:1 (WCAG AAA).
 */
internal fun colorScheme(seeds: Seeds, dark: Boolean, surfaces: Surfaces, highContrast: Boolean): ColorScheme {
    val tint = Hue.of(seeds.background)
    val families = Families(
        Hue.of(seeds.main),
        Hue.of(seeds.second),
        Hue.of(seeds.accent),
        neutral = tint.atMost(surfaces.background),
        variant = tint.atMost(surfaces.variant),
    )
    return if (dark) families.dark(highContrast) else families.light(highContrast)
}

/** A grey stays grey. */
private fun Hue.atMost(chroma: Double) = copy(chroma = minOf(this.chroma, chroma))

private class Families(val main: Hue, val second: Hue, val accent: Hue, val neutral: Hue, val variant: Hue) {
    private val error = Hue(degrees = 27.0, chroma = 0.19)

    fun light(high: Boolean): ColorScheme {
        val key = if (high) 30 else 40
        val text = if (high) 0 else 10
        return lightColorScheme(
            primary = main.tone(key),
            onPrimary = main.tone(100),
            primaryContainer = main.tone(90),
            onPrimaryContainer = main.tone(text),
            inversePrimary = main.tone(80),
            secondary = second.tone(key),
            onSecondary = second.tone(100),
            secondaryContainer = second.tone(90),
            onSecondaryContainer = second.tone(text),
            tertiary = accent.tone(key),
            onTertiary = accent.tone(100),
            tertiaryContainer = accent.tone(90),
            onTertiaryContainer = accent.tone(text),
            error = error.tone(key),
            onError = error.tone(100),
            errorContainer = error.tone(90),
            onErrorContainer = error.tone(text),
            background = neutral.tone(98),
            onBackground = neutral.tone(text),
            surface = neutral.tone(98),
            onSurface = neutral.tone(text),
            surfaceVariant = variant.tone(90),
            onSurfaceVariant = variant.tone(if (high) 20 else 30),
            surfaceTint = main.tone(key),
            inverseSurface = neutral.tone(20),
            inverseOnSurface = neutral.tone(95),
            outline = variant.tone(if (high) 35 else 50),
            outlineVariant = variant.tone(if (high) 60 else 80),
            scrim = Color.Black,
            surfaceBright = neutral.tone(98),
            surfaceDim = neutral.tone(87),
            surfaceContainerLowest = neutral.tone(100),
            surfaceContainerLow = neutral.tone(96),
            surfaceContainer = neutral.tone(94),
            surfaceContainerHigh = neutral.tone(92),
            surfaceContainerHighest = neutral.tone(90),
        ).fixed()
    }

    fun dark(high: Boolean): ColorScheme {
        val key = if (high) 90 else 80
        val onKey = if (high) 10 else 20
        val text = if (high) 98 else 90
        return darkColorScheme(
            primary = main.tone(key),
            onPrimary = main.tone(onKey),
            primaryContainer = main.tone(30),
            onPrimaryContainer = main.tone(text),
            inversePrimary = main.tone(40),
            secondary = second.tone(key),
            onSecondary = second.tone(onKey),
            secondaryContainer = second.tone(30),
            onSecondaryContainer = second.tone(text),
            tertiary = accent.tone(key),
            onTertiary = accent.tone(onKey),
            tertiaryContainer = accent.tone(30),
            onTertiaryContainer = accent.tone(text),
            error = error.tone(key),
            onError = error.tone(onKey),
            errorContainer = error.tone(30),
            onErrorContainer = error.tone(text),
            background = neutral.tone(6),
            onBackground = neutral.tone(text),
            surface = neutral.tone(6),
            onSurface = neutral.tone(text),
            surfaceVariant = variant.tone(30),
            onSurfaceVariant = variant.tone(if (high) 92 else 80),
            surfaceTint = main.tone(key),
            inverseSurface = neutral.tone(90),
            inverseOnSurface = neutral.tone(20),
            outline = variant.tone(if (high) 75 else 60),
            outlineVariant = variant.tone(if (high) 50 else 30),
            scrim = Color.Black,
            surfaceBright = neutral.tone(24),
            surfaceDim = neutral.tone(6),
            surfaceContainerLowest = neutral.tone(4),
            surfaceContainerLow = neutral.tone(10),
            surfaceContainer = neutral.tone(12),
            surfaceContainerHigh = neutral.tone(17),
            surfaceContainerHighest = neutral.tone(22),
        ).fixed()
    }

    /** The roles that are the same in light and dark. */
    private fun ColorScheme.fixed(): ColorScheme = copy(
        primaryFixed = main.tone(90),
        primaryFixedDim = main.tone(80),
        onPrimaryFixed = main.tone(10),
        onPrimaryFixedVariant = main.tone(30),
        secondaryFixed = second.tone(90),
        secondaryFixedDim = second.tone(80),
        onSecondaryFixed = second.tone(10),
        onSecondaryFixedVariant = second.tone(30),
        tertiaryFixed = accent.tone(90),
        tertiaryFixedDim = accent.tone(80),
        onTertiaryFixed = accent.tone(10),
        onTertiaryFixedVariant = accent.tone(30),
    )
}
