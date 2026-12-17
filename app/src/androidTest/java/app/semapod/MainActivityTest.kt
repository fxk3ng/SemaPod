/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Smoke test on a device: the app starts into its tabs, and the tabs switch. */
@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    @Test
    fun startsIntoTheTabs() {
        listOf(R.string.nav_library, R.string.nav_episodes, R.string.nav_search, R.string.nav_settings).forEach {
            composeRule.onAllNodesWithText(text(it)).onFirst().assertIsDisplayed()
        }
    }

    @Test
    fun theTabsSwitch() {
        val tab = { id: Int -> composeRule.onNode(hasText(text(id)) and isSelectable()) }
        tab(R.string.nav_library).assertIsSelected()
        tab(R.string.nav_settings).performClick()
        tab(R.string.nav_settings).assertIsSelected()
        tab(R.string.nav_library).assertIsNotSelected()
    }
}
