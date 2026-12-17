/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.screens

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import app.semapod.ui.theme.Appearance
import app.semapod.ui.theme.SemaPodTheme
import coil3.ColorImage
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import org.junit.Assume.assumeTrue
import java.io.File

/** Where the renders go; null unless Gradle ran with -Pscreens. */
internal val screensDir: File? = System.getProperty("semapod.screens")?.let(::File)

internal fun assumeScreens() = assumeTrue("run with -Pscreens", screensDir != null)

/** Fake cover art: a flat colour per URL, so lists look like lists of different shows. */
@OptIn(ExperimentalCoilApi::class)
private val covers = AsyncImagePreviewHandler { request ->
    val i = Math.floorMod(request.data.toString().hashCode(), COVER_COLORS.size)
    ColorImage(COVER_COLORS[i].toInt())
}

/** -PfontScale=2: the font size the listener may have set in Android, up to 200 %. */
private val fontScale = System.getProperty("semapod.fontScale")?.toFloat() ?: 1f

/**
 * Renders [content], checks that it is accessible (S5-36) and, with -Pscreens, writes `<name>-light.png` or
 * `<name>-dark.png`.
 */
@OptIn(ExperimentalCoilApi::class)
internal fun ComposeContentTestRule.render(
    name: String,
    dark: Boolean,
    appearance: Appearance = Appearance(),
    art: AsyncImagePreviewHandler = covers,
    /** How long work off the main thread (a waveform being read) may take before the picture is taken. */
    settleMs: Long = 0,
    content: @Composable () -> Unit,
) {
    setContent {
        CompositionLocalProvider(
            LocalInspectionMode provides true,
            LocalAsyncImagePreviewHandler provides art,
            LocalDensity provides Density(LocalDensity.current.density, fontScale),
        ) {
            SemaPodTheme(darkTheme = dark, appearance = appearance, content = content)
        }
    }
    waitForIdle()
    if (settleMs > 0) {
        val until = System.currentTimeMillis() + settleMs
        waitUntil(settleMs + SETTLE_SLACK_MS) { System.currentTimeMillis() > until }
        waitForIdle()
    }
    screensDir?.let { dir ->
        dir.mkdirs()
        val bitmap = onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name-${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, FULL_QUALITY, it)
        }
    }
    assertAccessible(name)
}

private const val FULL_QUALITY = 100
private const val SETTLE_SLACK_MS = 5_000L
private val COVER_COLORS = listOf(0xFF2E5E4EL, 0xFFB5523BL, 0xFF3B5BA5L, 0xFFD9A441L, 0xFF6B3FA0L, 0xFF1F7A8CL)
