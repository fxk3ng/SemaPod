/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.os

import app.semapod.ai.api.LanguageTag
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class SpeechLocalesTest {
    private fun tags(lang: String?, device: Locale) =
        SpeechLocales.candidates(lang?.let(LanguageTag::of), device).map { it.toLanguageTag() }

    @Test
    fun aBareLanguageTriesTheDeviceRegionThenTheMainOne() {
        assertEquals(listOf("de-AT", "de-DE", "de"), tags("de", Locale.forLanguageTag("de-AT")))
        assertEquals(listOf("de-DE", "de"), tags("de", Locale.forLanguageTag("en-GB")))
        assertEquals(listOf("en-GB", "en-US", "en"), tags("en", Locale.forLanguageTag("en-GB")))
    }

    @Test
    fun aFullTagComesFirstAndNoLanguageMeansTheDevice() {
        assertEquals(listOf("pt-PT", "pt-BR", "pt"), tags("pt-PT", Locale.forLanguageTag("de-DE")))
        assertEquals(listOf("fr-CH"), tags(null, Locale.forLanguageTag("fr-CH")))
        assertEquals(listOf("eo"), tags("eo", Locale.forLanguageTag("de-DE")))
    }

    @Test
    fun namesThatDifferBetweenFeedsAndTheRecogniserAreTranslated() {
        val device = Locale.forLanguageTag("de-DE")
        assertEquals(listOf("nb-NO", "nb"), tags("no", device))
        assertEquals(listOf("zh-TW", "cmn-Hant-TW", "cmn-Hans-CN", "zh-CN", "zh"), tags("zh-TW", device))
        assertEquals("cmn-Hans-CN", tags("zh", device).first())
    }

    @Test
    fun everyLanguageOnOfferIsAskedForWithARegionAndOnlyOnce() {
        val offered = SpeechLocales.languages
        assertEquals(offered.distinct(), offered)
        // Google's list for ML Kit speech recognition, both modes (2026-12-14).
        val documented = "ar zh da de en es fr hi id it ja ko nl pl pt ru sv th tr vi".split(' ')
        assertEquals(emptyList<String>(), documented - offered.toSet())
        offered.forEach {
            assertEquals(it, 2, tags(it, Locale.ROOT).last { t -> '-' in t }.substringAfterLast('-').length)
        }
    }

    @Test
    fun samplesBecomeLittleEndianPcm16Clipped() {
        val bytes = MlKitSpeechAsr.pcm16(floatArrayOf(0f, 1f, -2f))
        assertArrayEquals(byteArrayOf(0, 0, 0xFF.toByte(), 0x7F, 0x01, 0x80.toByte()), bytes)
    }
}
