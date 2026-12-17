/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import kotlin.test.Test
import kotlin.test.assertEquals

class SupportLinksTest {
    private fun of(
        tags: List<SupportLink> = emptyList(),
        channel: List<String?> = emptyList(),
        notes: List<String?> = emptyList(),
    ) = SupportLinks.of(tags, channel, notes)

    @Test
    fun whatTheFeedSaysComesFirstWithItsWording() {
        val links = of(
            tags = listOf(SupportLink(" https://ridge.example.org/support ", " Join the club ")),
            channel = listOf(
                "<p>Support us on <a href=\"https://www.patreon.com/ridgetalk?utm_source=x\">Patreon</a>!</p>",
            ),
        )
        assertEquals(
            listOf(
                SupportLink("https://ridge.example.org/support", "Join the club"),
                SupportLink("https://www.patreon.com/ridgetalk"),
            ),
            links,
        )
        assertEquals(listOf("ridge.example.org", "Patreon"), links.map { it.service })
    }

    @Test
    fun theSamePageIsListedOnce() {
        val links = of(
            tags = listOf(SupportLink("https://www.patreon.com/RidgeTalk/", "Support the show")),
            channel = listOf("patreon: https://patreon.com/ridgetalk."),
        )
        assertEquals(listOf("Support the show"), links.map { it.title })
    }

    @Test
    fun aGuestsPatreonInOneEpisodeIsNotTheShows() {
        val own = "Danke! https://steady.page/de/ridge-talk/about"
        val notes = List(10) { if (it == 4) "$own and our guest: https://www.patreon.com/someguest" else own }
        assertEquals(listOf("https://steady.page/de/ridge-talk/about"), of(notes = notes).map { it.url })
        assertEquals(emptyList(), of(notes = notes.take(2))) // too few to tell
        assertEquals(emptyList(), of(notes = List(10) { if (it < 4) own else "nothing" }))
    }

    @Test
    fun theRecipientInAQueryStaysTrackingGoes() {
        val text = "https://www.paypal.com/donate/?hosted_button_id=ABC123&amp;utm_campaign=ep5#top"
        assertEquals(
            listOf("https://www.paypal.com/donate/?hosted_button_id=ABC123"),
            of(channel = listOf(text)).map { it.url },
        )
    }

    @Test
    fun anAmpersandMayBeWrittenAsANumber() {
        val text = "<a href='https://www.paypal.com/cgi-bin/webscr?cmd=_s-xclick&#038;hosted_button_id=ABC123'>Tip</a>"
        assertEquals(
            listOf("https://www.paypal.com/cgi-bin/webscr?cmd=_s-xclick&hosted_button_id=ABC123"),
            of(channel = listOf(text)).map { it.url },
        )
    }

    @Test
    fun otherPagesOfAServiceAreNotSupportLinks() {
        val text = "https://www.patreon.com/posts/ep-12-114789 https://www.patreon.com https://notpatreon.com/ridge " +
            "https://ridge.supercast.com https://ridge.memberful.com/posts/9"
        assertEquals(listOf("https://ridge.supercast.com"), of(channel = listOf(text)).map { it.url })
    }

    @Test
    fun onlyWebAddressesAreOpened() {
        val tags = listOf("javascript:alert(1)", "lightning:abc", "intent://x", "").map { SupportLink(it) }
        assertEquals(emptyList(), of(tags = tags))
    }

    @Test
    fun storedAndReadAgain() {
        val links = listOf(SupportLink("https://ko-fi.com/ridge"), SupportLink("https://ridge.example.org/s", "Join"))
        assertEquals(links, SupportLinks.decode(SupportLinks.encode(links)))
        assertEquals(null, SupportLinks.encode(emptyList()))
        assertEquals(emptyList(), SupportLinks.decode(null))
        assertEquals(emptyList(), SupportLinks.decode("not json"))
    }
}
