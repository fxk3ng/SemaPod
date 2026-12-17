/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** The app's theme as [appearance] says (S5-32): colours, shapes, letters, size. The default is Material You. */
@Composable
fun SemaPodTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    appearance: Appearance = Appearance(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val look = appearance.look
    val density = LocalDensity.current
    // The configuration: a new wallpaper changes the system's colours through it.
    val colors = remember(LocalConfiguration.current, darkTheme, appearance) { colors(context, appearance, darkTheme) }
    CompositionLocalProvider(LocalDensity provides Density(density.density * look.size.factor, density.fontScale)) {
        MaterialTheme(
            colorScheme = colors,
            shapes = remember(look.corners) { shapes(look.corners) },
            typography = remember(look.lettering) { typography(look.lettering) },
            content = content,
        )
    }
}

private fun colors(context: Context, appearance: Appearance, dark: Boolean): ColorScheme {
    val look = appearance.look
    val asTheSystemMakesThem = look.surfaces == Surfaces.TINTED && !look.highContrast
    val scheme = when {
        look.palette != Palette.WALLPAPER || !asTheSystemMakesThem ->
            colorScheme(context.seeds(appearance), dark, look.surfaces, look.highContrast)

        dark -> dynamicDarkColorScheme(context)

        else -> dynamicLightColorScheme(context)
    }
    return if (dark && appearance.pureBlack) scheme.pureBlack() else scheme
}

/** The colours in use, also the wallpaper's, as the system derived them. minSdk is 31, so they always exist. */
internal fun Context.seeds(appearance: Appearance): Seeds = when (val p = appearance.look.palette) {
    Palette.WALLPAPER -> Seeds(
        Color(getColor(android.R.color.system_accent1_500)),
        Color(getColor(android.R.color.system_accent2_500)),
        Color(getColor(android.R.color.system_accent3_500)),
        Color(getColor(android.R.color.system_neutral1_500)),
    )

    Palette.OWN -> appearance.own

    else -> checkNotNull(p.seeds)
}

/** Screens on black; cards, sheets and bars keep their container tones above it, so they still stand out. */
internal fun ColorScheme.pureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
)
