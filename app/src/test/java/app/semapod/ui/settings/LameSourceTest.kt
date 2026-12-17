/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.zip.ZipInputStream

/** S5-30: the app carries LAME's source as built (LGPL-2.0 §6(a)): the library, its build files, the licence. */
@RunWith(RobolectricTestRunner::class)
class LameSourceTest {
    @Test
    fun theAppShipsTheSourceItsLameWasBuiltFrom() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val names = ZipInputStream(context.assets.open(LAME_SOURCE)).use { zip ->
            generateSequence { zip.nextEntry?.name }.toList()
        }
        listOf(
            "lame/libmp3lame/lame.c",
            "lame/include/lame.h",
            "lame/COPYING",
            "config/config.h",
            "Android.mk",
            "LAME-NOTICE.txt",
            "LAME-LGPL-2.0.txt",
        ).forEach { assertTrue("$it in $LAME_SOURCE", it in names) }
    }
}
