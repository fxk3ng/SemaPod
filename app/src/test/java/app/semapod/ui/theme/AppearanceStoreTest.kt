/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.theme

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S5-32: the look survives a restart; what a newer version stored falls back to the default. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AppearanceStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun everythingComesBack() {
        assertEquals(Appearance(), AppearanceStore(context).appearance.value)
        val own = Seeds.of(0xFF112233, 0xFF445566, 0xFF778899, 0xFFAABBCC)
        val changed = Appearance(
            ThemeMode.DARK,
            pureBlack = true,
            hideBarOnScroll = false,
            AppTheme.TERMINAL.look.copy(palette = Palette.OWN, highContrast = true),
            own,
        )
        AppearanceStore(context).update { changed }
        assertEquals(changed, AppearanceStore(context).appearance.value)
    }

    @Test
    fun unknownValuesAreTheDefault() {
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit()
            .putString("palette", "FUTURE").putString("own_MAIN", "blue").putString("corners", "SQUARE").commit()
        val a = AppearanceStore(context).appearance.value
        assertEquals(Palette.WALLPAPER, a.look.palette)
        assertEquals(Corners.SQUARE, a.look.corners)
        assertEquals(DEFAULT_OWN, a.own)
        assertEquals(Color(0xFF0B6E99), a.own.main)
    }
}
