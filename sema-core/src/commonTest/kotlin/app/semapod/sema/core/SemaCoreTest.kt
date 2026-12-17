/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core

import app.semapod.ai.api.AiApi
import app.semapod.ai.fake.FakeProviders
import kotlin.test.Test
import kotlin.test.assertEquals

class SemaCoreTest {
    @Test
    fun versionsStartAtZero() {
        assertEquals(0, SemaCore.PIPELINE_VERSION)
        assertEquals(3, AiApi.CONTRACT_VERSION)
    }

    @Test
    fun fakeProvidersAreOnTheTestClasspath() {
        assertEquals("fake", FakeProviders.ID)
    }
}
