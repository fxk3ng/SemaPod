/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.os

import app.semapod.ai.api.ModelProgress
import app.semapod.ai.api.ModelState
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelProgressTest {
    @Test
    fun theSizeToldAtTheStartStaysWithEveryStep() = runBlocking {
        val steps = flowOf(
            DownloadStatus.DownloadStarted(100),
            DownloadStatus.DownloadProgress(40),
            DownloadStatus.DownloadCompleted,
        ).progress().toList()
        assertEquals(listOf(ModelProgress.Running(0, 100), ModelProgress.Running(40, 100), ModelProgress.Done), steps)
    }

    @Test
    fun statesAreTranslatedAndUnknownOnesAreUnavailable() {
        assertEquals(ModelState.READY, modelState(FeatureStatus.AVAILABLE))
        assertEquals(ModelState.DOWNLOADABLE, modelState(FeatureStatus.DOWNLOADABLE))
        assertEquals(ModelState.DOWNLOADING, modelState(FeatureStatus.DOWNLOADING))
        assertEquals(ModelState.UNAVAILABLE, modelState(FeatureStatus.UNAVAILABLE))
        assertEquals(ModelState.UNAVAILABLE, modelState(77))
    }
}
