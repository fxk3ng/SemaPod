/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.ads.AdCues
import app.semapod.sema.core.ads.SponsorChapters
import app.semapod.sema.core.chapters.LexicalEmbedder
import app.semapod.sema.core.journal.Teaser
import app.semapod.sema.core.people.CastEvidence
import app.semapod.sema.core.people.CastMaterial
import app.semapod.sema.core.people.EpisodeInfo
import app.semapod.sema.core.publisher.SpeakerLabel
import app.semapod.sema.core.summary.SummaryStage
import app.semapod.sema.core.text.Lexicons
import app.semapod.sema.core.text.TextLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * S5-47: Android's regular expressions are ICU's, not Java's, which the unit tests run on. So every language's
 * patterns are compiled here, and one language per script has to find its ad.
 */
@RunWith(AndroidJUnit4::class)
class LanguagesOnAndroidTest {
    @Test
    fun everyLanguagesPatternsCompile() {
        Lexicons.languages.forEach { AdCues.of("test", LanguageTag.of(it)) }
        assertTrue(Lexicons.every.all { SponsorChapters.isSponsor(it.ad) })
        assertEquals("Text" to "Спикер 2", SpeakerLabel.split("Спикер 2: Text", null))
        Teaser.of("Title", null, null, "Eine Folge über Brücken und wie sie gebaut werden.")
        assertTrue(SummaryStage.looksLikeRefusal("Je ne peux pas vous aider"))
        assertTrue(LexicalEmbedder().vector("これは新しい橋の話です").any { it != 0f })
    }

    @Test
    fun anAdIsFoundInEveryScript() {
        val strong = setOf(AdCues.SPONSOR, AdCues.CODE, AdCues.OFFER)
        val reads = mapOf(
            "fr" to "Cet épisode est sponsorisé par Solfromage. Avec le code POD, vous avez 20 % de réduction.",
            "ru" to "Спонсор этого выпуска — Сыросолнце. По промокоду ПОД скидка 20 процентов.",
            "el" to "Χορηγός του επεισοδίου είναι η Ηλιοτύρι. Με κωδικό POD έχετε 20 % έκπτωση.",
            "ar" to "هذه الحلقة برعاية جبنة الشمس. استخدموا كود POD واحصلوا على خصم 20 بالمئة.",
            "hi" to "इस एपिसोड के प्रायोजक हैं सूरज पनीर। कूपन कोड POD से 20 प्रतिशत की छूट मिलेगी।",
            "ja" to "この番組は太陽チーズの提供でお送りします。クーポンコードPODで20%オフです。",
            "ko" to "이번 에피소드는 해치즈의 협찬으로 제작되었습니다. 할인코드 POD를 쓰면 20% 할인됩니다.",
            "th" to "รายการนี้สนับสนุนโดยชีสตะวัน ใส่โค้ดส่วนลด POD รับส่วนลด 20 เปอร์เซ็นต์",
        )
        assertEquals(
            reads.mapValues { strong },
            reads.mapValues { (l, t) ->
                AdCues.of(t, LanguageTag.of(l)) intersect
                    strong
            },
        )
        // Latin and Cyrillic are shared by many languages: there a text has to be longer.
        val named = reads.keys - "fr" - "ru"
        assertEquals(named.associateWith { it }, named.associateWith { TextLanguage.of(reads.getValue(it), 2)?.value })
    }

    @Test
    fun aGuestIsFoundWithAndWithoutCapitals() {
        fun guests(notes: String): List<String> {
            val info = EpisodeInfo(1, null, "12", notes, emptyList(), emptyList(), null)
            return CastEvidence.decide(CastMaterial(info, emptyList()), null).guests
        }
        assertEquals(listOf("Мара Зеленцова"), guests("Гость выпуска: Мара Зеленцова, астроном."))
        assertEquals(listOf("緑川まら"), guests("ゲスト：緑川まら（天文学者）"))
        assertEquals(listOf("मारा हरितकर"), guests("अतिथि: मारा हरितकर"))
    }
}
