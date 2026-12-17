/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.os

import app.semapod.ai.api.AsrQuality
import app.semapod.ai.api.LanguageTag
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechPaceTest {
    /** S5-13: German held its WER up to 16× (S2-04i), so it is fed at twice the rate; English stays where it was. */
    @Test
    fun germanIsFedTwiceAsFastOthersAsBefore() {
        assertEquals(8, MlKitSpeechAsr.pace(LanguageTag.of("de"), AsrQuality.BEST))
        assertEquals(12, MlKitSpeechAsr.pace(LanguageTag.of("de-AT"), AsrQuality.FAST))
        assertEquals(4, MlKitSpeechAsr.pace(LanguageTag.of("en-US"), AsrQuality.BEST))
        assertEquals(8, MlKitSpeechAsr.pace(LanguageTag.of("fr"), AsrQuality.FAST))
    }
}
