/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S5-06: what TalkBack gets on the first screen a new listener sees. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class LibraryAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun theAddButtonIsOneLabelledActionOnTheEmptyLibrary() {
        compose.setContent {
            LibraryScreen(
                subscriptions = emptyList(),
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
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        // TalkBack reads the merged node: it needs the label there, not only drawn inside.
        compose.onNode(hasClickAction() and (hasText(LABEL) or hasContentDescription(LABEL))).assertIsDisplayed()
    }

    private companion object {
        const val SETTLE_MS = 2_000L
        const val LABEL = "Add podcast"
    }
}
