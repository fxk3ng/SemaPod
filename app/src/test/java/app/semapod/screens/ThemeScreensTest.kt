/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import app.semapod.ui.library.LibraryLayout
import app.semapod.ui.library.LibraryScreen
import app.semapod.ui.library.PodcastItemActions
import app.semapod.ui.settings.AppearancePage
import app.semapod.ui.theme.AppTheme
import app.semapod.ui.theme.Appearance
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S5-32: each theme on the library and on its own settings page, as PNG (only with -Pscreens). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class ThemeScreensTest(private val theme: AppTheme, private val dark: Boolean) {
    @get:Rule val compose = createComposeRule()

    @Before fun only() = assumeScreens()

    private val appearance = Appearance(look = theme.look)

    @Test
    fun settings() = compose.render("theme-$theme-settings", dark, appearance) {
        Surface { Column { AppearancePage(appearance, {}) } }
    }

    @Test
    fun library() = compose.render("theme-$theme-library", dark, appearance) {
        LibraryScreen(
            subscriptions = Samples.podcasts,
            layout = LibraryLayout(),
            onLayout = {},
            refreshing = false,
            busy = false,
            snackbar = remember { SnackbarHostState() },
            onRefresh = {},
            onSubscribe = { _, _ -> },
            itemActions = PodcastItemActions(),
        )
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dark={1}")
        fun themes() = AppTheme.entries.flatMap { t -> listOf(false, true).map { arrayOf<Any>(t, it) } }
    }
}
