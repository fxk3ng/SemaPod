/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber") // sizes and factors in tables

package app.semapod.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** How round cards, chips, covers, dialogs and sheets are, as a factor on Material's 4/8/12/16/28 dp. */
enum class Corners(val factor: Float) { SQUARE(0f), SLIGHT(0.4f), ROUND(1f), VERY_ROUND(1.75f) }

/** The typeface; all of them are on every Android phone. */
enum class Lettering { PLAIN, SERIF, CONDENSED, BOLD, MONO }

/** Everything's size, text and controls together; the phone's own font size still applies on top. */
enum class UiSize(val factor: Float) { COMPACT(0.92f), NORMAL(1f), LARGE(1.1f) }

/** S5-32: the look: colours, shapes, letters, surfaces and size. Light or dark is separate ([Appearance.mode]). */
data class Look(
    val palette: Palette = Palette.WALLPAPER,
    val corners: Corners = Corners.ROUND,
    val lettering: Lettering = Lettering.PLAIN,
    val surfaces: Surfaces = Surfaces.TINTED,
    val size: UiSize = UiSize.NORMAL,
    /** Text at 7:1 (WCAG AAA) instead of 4.5:1. */
    val highContrast: Boolean = false,
)

/** S5-32: complete looks to start from; every part can be changed afterwards. */
enum class AppTheme(val look: Look) {
    /** Material You, SemaPod's look until now. */
    CLASSIC(Look()),
    MAGAZINE(Look(Palette.BURGUNDY, Corners.SQUARE, Lettering.SERIF, Surfaces.COLORFUL)),
    STUDIO(Look(Palette.AMBER, Corners.SLIGHT, Lettering.CONDENSED, Surfaces.NEUTRAL)),
    POP(Look(Palette.POP, Corners.VERY_ROUND, Lettering.BOLD, Surfaces.COLORFUL)),
    NORDIC(Look(Palette.FJORD, Corners.SLIGHT, Lettering.PLAIN, Surfaces.TINTED)),
    CABIN(Look(Palette.FOREST, Corners.VERY_ROUND, Lettering.SERIF, Surfaces.COLORFUL)),
    TERMINAL(Look(Palette.PHOSPHOR, Corners.SQUARE, Lettering.MONO, Surfaces.COLORFUL, UiSize.COMPACT)),
    CLEAR(Look(Palette.OCEAN, Corners.ROUND, Lettering.PLAIN, Surfaces.NEUTRAL, UiSize.LARGE, highContrast = true)),
    ;

    companion object {
        /** The theme [look] is, unless something in it was changed. */
        fun of(look: Look): AppTheme? = entries.firstOrNull { it.look == look }
    }
}

/** What the listener's own palette starts from. */
val DEFAULT_OWN = Seeds(Color(0xFF0B6E99), Color(0xFF4F7C8A), Color(0xFFD98A1F), Color(0xFF6B8A96))

internal fun shapes(corners: Corners): Shapes {
    fun round(dp: Int) = RoundedCornerShape((dp * corners.factor).dp)
    return Shapes(round(4), round(8), round(12), round(16), round(28))
}

internal fun typography(lettering: Lettering): Typography {
    val base = Typography()
    return when (lettering) {
        Lettering.PLAIN -> base

        Lettering.SERIF -> base.headings { it.copy(fontFamily = FontFamily.Serif) }

        Lettering.BOLD -> base.headings { it.copy(fontWeight = FontWeight.ExtraBold) }

        Lettering.CONDENSED -> base.headings {
            it.copy(fontFamily = CONDENSED, fontWeight = FontWeight.Bold, letterSpacing = it.letterSpacing)
        }

        Lettering.MONO -> base.headings { it.copy(fontFamily = FontFamily.Monospace) }
            .texts { it.copy(fontFamily = FontFamily.Monospace) }
    }
}

private val CONDENSED = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.Bold).map {
        Font(DeviceFontFamilyName("sans-serif-condensed"), it)
    },
)

private fun Typography.headings(change: (TextStyle) -> TextStyle) = copy(
    displayLarge = change(displayLarge),
    displayMedium = change(displayMedium),
    displaySmall = change(displaySmall),
    headlineLarge = change(headlineLarge),
    headlineMedium = change(headlineMedium),
    headlineSmall = change(headlineSmall),
    titleLarge = change(titleLarge),
    titleMedium = change(titleMedium),
    titleSmall = change(titleSmall),
)

private fun Typography.texts(change: (TextStyle) -> TextStyle) = copy(
    bodyLarge = change(bodyLarge),
    bodyMedium = change(bodyMedium),
    bodySmall = change(bodySmall),
    labelLarge = change(labelLarge),
    labelMedium = change(labelMedium),
    labelSmall = change(labelSmall),
)
