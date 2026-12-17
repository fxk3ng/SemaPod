/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.notify

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S4-05: `semapod://episode/{guid}?t=`. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class DeepLinkTest {
    private fun open(link: String) = DeepLink.from(Intent(Intent.ACTION_VIEW, Uri.parse(link)))

    @Test
    fun aLinkNamesAnEpisodeAndAMoment() {
        assertEquals(DeepLink.Guid("abc-12", 754_000), open("semapod://episode/abc-12?t=754"))
        assertEquals(DeepLink.Guid("abc-12", null), open("semapod://episode/abc-12"))
    }

    @Test
    fun anyGuidSurvivesTheLink() {
        listOf("https://a.example/?p=12&x=ä", "tag:a.example,2026:/ep 1", "50% #1").forEach { guid ->
            val link = DeepLink.Guid(guid, 5_000)
            assertEquals(link, DeepLink.from(link.intent(Intent())))
            assertEquals(link, open(DeepLink.uri(guid, 5_999).toString()))
        }
        assertEquals(DeepLink.Guid("https://a.example/12", 9_000), open("semapod://episode/https://a.example/12?t=9"))
    }

    @Test
    fun otherLinksOpenNothing() {
        listOf("semapod://episode/", "semapod:episode", "semapod://other/abc", "https://a.example/episode/abc")
            .forEach { assertNull(it, open(it)) }
        listOf("-5", "x", "99999999999999").forEach {
            assertEquals(DeepLink.Guid("a", null), open("semapod://episode/a?t=$it"))
        }
    }
}
