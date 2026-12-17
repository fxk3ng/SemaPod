/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.theme

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Light or dark: as the phone is set, or always one of them (S5-10). */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** How the whole app looks (S5-10, Settings → Appearance). */
data class Appearance(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    /** Dark backgrounds fully black: OLED pixels off, less glare at night. Only in dark mode. */
    val pureBlack: Boolean = false,
    /** S5-15: the tab bar slides away while a list scrolls down and comes back on scrolling up. */
    val hideBarOnScroll: Boolean = true,
    /** S5-32: colours, shapes, letters, surfaces, size. */
    val look: Look = Look(),
    /** The listener's own colours ([Palette.OWN]); kept while another palette is in use. */
    val own: Seeds = DEFAULT_OWN,
) {
    fun dark(systemDark: Boolean): Boolean = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    /** One colour changed: the palette [inUse] becomes the listener's own, with that colour in it. */
    fun withColor(role: SeedRole, color: Color, inUse: Seeds): Appearance {
        // A background colour on neutral surfaces would change nothing.
        val surfaces = if (role == SeedRole.BACKGROUND) Surfaces.COLORFUL else look.surfaces
        return copy(own = inUse.with(role, color), look = look.copy(palette = Palette.OWN, surfaces = surfaces))
    }
}

@Singleton
class AppearanceStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val appearance: StateFlow<Appearance> = state.asStateFlow()

    private fun read(): Appearance {
        val d = Look()
        return Appearance(
            mode = choice(KEY_MODE, ThemeMode.SYSTEM),
            pureBlack = prefs.getBoolean(KEY_PURE_BLACK, false),
            hideBarOnScroll = prefs.getBoolean(KEY_HIDE_BAR, true),
            look = Look(
                palette = choice(KEY_PALETTE, d.palette),
                corners = choice(KEY_CORNERS, d.corners),
                lettering = choice(KEY_LETTERING, d.lettering),
                surfaces = choice(KEY_SURFACES, d.surfaces),
                size = choice(KEY_SIZE, d.size),
                highContrast = prefs.getBoolean(KEY_CONTRAST, d.highContrast),
            ),
            own = SeedRole.entries.fold(DEFAULT_OWN) { seeds, role ->
                prefs.getString(KEY_OWN + role.name, null)?.let(::parseHex)?.let { seeds.with(role, it) } ?: seeds
            },
        )
    }

    /** The stored choice by name; an unknown one (from a newer version's backup) is the default. */
    private inline fun <reified T : Enum<T>> choice(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == prefs.getString(key, null) } ?: default

    fun update(transform: (Appearance) -> Appearance) {
        val next = transform(state.value)
        prefs.edit {
            putString(KEY_MODE, next.mode.name)
            putBoolean(KEY_PURE_BLACK, next.pureBlack)
            putBoolean(KEY_HIDE_BAR, next.hideBarOnScroll)
            putString(KEY_PALETTE, next.look.palette.name)
            putString(KEY_CORNERS, next.look.corners.name)
            putString(KEY_LETTERING, next.look.lettering.name)
            putString(KEY_SURFACES, next.look.surfaces.name)
            putString(KEY_SIZE, next.look.size.name)
            putBoolean(KEY_CONTRAST, next.look.highContrast)
            SeedRole.entries.forEach { putString(KEY_OWN + it.name, next.own[it].hex()) }
        }
        state.value = next
    }

    private companion object {
        const val PREFS = "appearance"
        const val KEY_MODE = "mode"
        const val KEY_PURE_BLACK = "pure_black"
        const val KEY_HIDE_BAR = "hide_bar_on_scroll"
        const val KEY_PALETTE = "palette"
        const val KEY_CORNERS = "corners"
        const val KEY_LETTERING = "lettering"
        const val KEY_SURFACES = "surfaces"
        const val KEY_SIZE = "ui_size"
        const val KEY_CONTRAST = "high_contrast"
        const val KEY_OWN = "own_"
    }
}
