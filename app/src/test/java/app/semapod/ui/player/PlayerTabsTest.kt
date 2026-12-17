/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerTabsTest {
    @Test
    fun theTranscriptTabShowsForThePhonesOwnTranscriptToo() {
        assertEquals(listOf(PlayerTab.BOOKMARKS), PlayerContent().tabs())
        assertEquals(listOf(PlayerTab.TRANSCRIPT, PlayerTab.BOOKMARKS), PlayerContent(ownTranscript = true).tabs())
    }
}
