/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.sema.core.publisher.SupportLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** S5-56: the button opens the publisher's page, and asks which one if there are several. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class SupportPodcastTest {
    @get:Rule val compose = createComposeRule()

    private val opened: String?
        get() = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity?.dataString

    private fun show(vararg links: SupportLink) = compose.setContent { SupportPodcast(links.toList()) }

    @Test
    fun onePageOpensAtOnce() {
        show(SupportLink("https://ridge.example.org/support", "Join the club"))
        assertNull(opened)
        compose.onNodeWithText("Support this podcast").performClick()
        assertEquals("https://ridge.example.org/support", opened)
    }

    @Test
    fun severalPagesAreAChoice() {
        show(
            SupportLink("https://ridge.example.org/support", "Join the club"),
            SupportLink("https://www.patreon.com/ridgetalk"),
        )
        compose.onNodeWithText("Support this podcast").performClick()
        compose.onNodeWithText("Join the club").assertIsDisplayed()
        assertNull(opened)
        compose.onNodeWithText("Patreon").performClick()
        assertEquals("https://www.patreon.com/ridgetalk", opened)
    }

    @Test
    fun nothingWithoutAPage() {
        show()
        compose.onNodeWithText("Support this podcast").assertDoesNotExist()
    }
}
