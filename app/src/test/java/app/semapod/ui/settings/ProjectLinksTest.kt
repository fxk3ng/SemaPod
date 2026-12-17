/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.semapod.LocalTabs
import app.semapod.Tab
import app.semapod.TabRail
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** S5-39: the support page and the source, only with an address; the Today tab, only when switched on. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class ProjectLinksTest {
    @get:Rule val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) = compose.setContent { MaterialTheme { content() } }

    private fun started(): Intent = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
        .nextStartedActivity

    @Test
    fun theSupportCardOpensItsPageInTheBrowser() {
        show { SupportCard(url = "https://support.example.org/semapod") }
        compose.onNodeWithText("Support SemaPod").performClick()
        val intent = started()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://support.example.org/semapod", intent.dataString)
    }

    @Test
    fun withoutAnAddressThereIsNothingToTap() {
        show {
            SupportCard(url = "")
            ProjectLinks(support = "", source = "https://code.example.org/semapod")
        }
        compose.onAllNodesWithText("Support SemaPod").assertCountEquals(0)
        compose.onNodeWithText("Source code").assertIsDisplayed()
    }

    @Test
    fun theTodayTabIsSwitchedOnInTheSettings() {
        var asked: Boolean? = null
        show { TabSettings(today = false, onToday = { asked = it }) }
        compose.onNodeWithText("Today tab").performClick()
        assertEquals(true, asked)
    }

    @Test
    fun theBarShowsTodayOnlyWhenItIsOn() {
        assertEquals(Tab.entries - Tab.TODAY, Tab.shown(today = false))
        show { CompositionLocalProvider(LocalTabs provides Tab.shown(today = true)) { TabRail(Tab.LIBRARY, {}) } }
        compose.onNodeWithText("Today").assertIsDisplayed()
        compose.onNodeWithText("Settings").assertIsDisplayed()
    }
}
