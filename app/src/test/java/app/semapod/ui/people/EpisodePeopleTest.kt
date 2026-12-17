/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S5-31: hosts and guests each under their own headline. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class EpisodePeopleTest {
    @get:Rule val compose = createComposeRule()

    private val opened = mutableListOf<String>()

    private fun person(name: String, host: Boolean) =
        PersonView(name.lowercase(), name, host, null, null, null, null, null, emptyList())

    private fun show(vararg people: PersonView) = compose.setContent {
        MaterialTheme { Column { EpisodePeople(people.toList(), { opened += it }) } }
    }

    private fun top(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().top

    @Test
    fun hostsComeFirstThenGuestsEachUnderTheirHeadline() {
        show(person("Lea Sommer", false), person("Gustav Holm", true), person("Paul Ritter", false))
        assertTrue(top("Host") < top("Gustav Holm"))
        assertTrue(top("Gustav Holm") < top("Guests"))
        assertTrue(top("Guests") < top("Lea Sommer"))
        compose.onNodeWithText("Paul Ritter").performClick()
        assertEquals(listOf("paul ritter"), opened)
    }

    @Test
    fun withoutGuestsThereIsNoGuestHeadline() {
        show(person("Anna Berg", true), person("Carl Dorn", true))
        compose.onNodeWithText("Hosts").assertIsDisplayed()
        compose.onNodeWithText("Guest").assertDoesNotExist()
        compose.onNodeWithText("Guests").assertDoesNotExist()
    }

    @Test
    fun withOneGuestOnly() {
        show(person("Ida Jung", false))
        compose.onNodeWithText("Guest").assertIsDisplayed()
        compose.onNodeWithText("Host").assertDoesNotExist()
    }
}
