/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.annotation.StringRes
import app.semapod.R
import app.semapod.ui.theme.AppTheme
import app.semapod.ui.theme.Corners
import app.semapod.ui.theme.Lettering
import app.semapod.ui.theme.Palette
import app.semapod.ui.theme.SeedRole
import app.semapod.ui.theme.Surfaces
import app.semapod.ui.theme.ThemeMode
import app.semapod.ui.theme.UiSize

@StringRes
internal fun ThemeMode.label() = when (this) {
    ThemeMode.SYSTEM -> R.string.settings_theme_system
    ThemeMode.LIGHT -> R.string.settings_theme_light
    ThemeMode.DARK -> R.string.settings_theme_dark
}

@StringRes
internal fun AppTheme.label() = when (this) {
    AppTheme.CLASSIC -> R.string.theme_classic
    AppTheme.MAGAZINE -> R.string.theme_magazine
    AppTheme.STUDIO -> R.string.theme_studio
    AppTheme.POP -> R.string.theme_pop
    AppTheme.NORDIC -> R.string.theme_nordic
    AppTheme.CABIN -> R.string.theme_cabin
    AppTheme.TERMINAL -> R.string.theme_terminal
    AppTheme.CLEAR -> R.string.theme_clear
}

private val PALETTES = mapOf(
    Palette.WALLPAPER to R.string.palette_wallpaper,
    Palette.OCEAN to R.string.palette_ocean,
    Palette.FJORD to R.string.palette_fjord,
    Palette.MINT to R.string.palette_mint,
    Palette.FOREST to R.string.palette_forest,
    Palette.AMBER to R.string.palette_amber,
    Palette.COPPER to R.string.palette_copper,
    Palette.SUNSET to R.string.palette_sunset,
    Palette.BURGUNDY to R.string.palette_burgundy,
    Palette.ROSE to R.string.palette_rose,
    Palette.POP to R.string.palette_pop,
    Palette.LAVENDER to R.string.palette_lavender,
    Palette.PHOSPHOR to R.string.palette_phosphor,
    Palette.GRAPHITE to R.string.palette_graphite,
    Palette.OWN to R.string.palette_own,
)

@StringRes
internal fun Palette.label() = PALETTES.getValue(this)

@StringRes
internal fun SeedRole.label() = when (this) {
    SeedRole.MAIN -> R.string.color_main
    SeedRole.SECOND -> R.string.color_second
    SeedRole.ACCENT -> R.string.color_accent
    SeedRole.BACKGROUND -> R.string.color_background
}

@StringRes
internal fun SeedRole.detail() = when (this) {
    SeedRole.MAIN -> R.string.color_main_detail
    SeedRole.SECOND -> R.string.color_second_detail
    SeedRole.ACCENT -> R.string.color_accent_detail
    SeedRole.BACKGROUND -> R.string.color_background_detail
}

@StringRes
internal fun Corners.label() = when (this) {
    Corners.SQUARE -> R.string.corners_square
    Corners.SLIGHT -> R.string.corners_slight
    Corners.ROUND -> R.string.corners_round
    Corners.VERY_ROUND -> R.string.corners_very_round
}

@StringRes
internal fun Lettering.label() = when (this) {
    Lettering.PLAIN -> R.string.lettering_plain
    Lettering.SERIF -> R.string.lettering_serif
    Lettering.CONDENSED -> R.string.lettering_condensed
    Lettering.BOLD -> R.string.lettering_bold
    Lettering.MONO -> R.string.lettering_mono
}

@StringRes
internal fun Surfaces.label() = when (this) {
    Surfaces.NEUTRAL -> R.string.surfaces_neutral
    Surfaces.TINTED -> R.string.surfaces_tinted
    Surfaces.COLORFUL -> R.string.surfaces_colorful
}

@StringRes
internal fun UiSize.label() = when (this) {
    UiSize.COMPACT -> R.string.size_compact
    UiSize.NORMAL -> R.string.size_normal
    UiSize.LARGE -> R.string.size_large
}
