/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.zip.ZipInputStream

/** S5-37: the texts Settings → About offers are in the app, and those they point to as well. */
@RunWith(RobolectricTestRunner::class)
class LicensesTest {
    private val assets = ApplicationProvider.getApplicationContext<Context>().assets

    private fun text(name: String) = assets.open(name).bufferedReader().use { it.readText() }

    @Test
    fun everyListedLicenceOpens() {
        LICENSES.forEach { (title, asset) -> assertTrue(title, text(asset).length > 200) }
        assertTrue(LICENSES.any { it.first == "Apache License 2.0" }) // the notices refer to it by this title
    }

    @Test
    fun theCratesUnderMitCarryTheirCopyright() {
        val notice = text("licenses/CLEAN-SPEECH-NOTICE.txt")
        listOf("rubato 0.14.1", "realfft 3.5.1", "nom 7.1.3", "UNICODE LICENSE V3").forEach {
            assertTrue(
                it,
                it in notice,
            )
        }
    }

    @Test
    fun litertsNoticeIsItsOwn() {
        val files = ZipInputStream(assets.open(LITERT_NOTICE)).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().size }
        }
        assertEquals(setOf("LICENSE", "THIRD_PARTY_NOTICE.txt"), files.keys)
        assertTrue(files.getValue("THIRD_PARTY_NOTICE.txt") > 1_000_000)
    }
}
