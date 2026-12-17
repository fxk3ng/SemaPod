/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.VANILLA_ICE_CREAM])
class AnalysisNotificationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun foregroundAnalysisIsMediaProcessingWithProgressAndStop() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val info = AnalysisNotification.foregroundInfo(context, UUID.randomUUID(), 23_990, "Kettle", 0.456f)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING, info.foregroundServiceType)
        val n = info.notification
        assertEquals(45, n.extras.getInt(Notification.EXTRA_PROGRESS))
        assertEquals("Kettle", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(n.extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains("45 %"))
        assertEquals(1, n.actions.size) // Stop
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
    }

    @Test
    fun onlyApi35HasTheMediaProcessingType() {
        assertTrue(AnalysisNotification.supported(Build.VERSION_CODES.VANILLA_ICE_CREAM))
        assertFalse(AnalysisNotification.supported(Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(100, AnalysisNotification.percent(1.3f))
    }
}
