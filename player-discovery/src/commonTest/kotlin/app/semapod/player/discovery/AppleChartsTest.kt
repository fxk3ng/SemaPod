/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppleChartsTest {
    @Test
    fun chartOrderIsKeptAndShowsWithoutFeedAreLeftOut() = runTest {
        val urls = mutableListOf<String>()
        val charts = AppleCharts({ url, _ ->
            urls += url
            HttpResponse(
                200,
                if ("podcasts.json" in url) {
                    """{"feed":{"results":[{"id":"3","name":"C"},{"id":"1","name":"A"},{"id":"2","name":"B"}]}}"""
                } else {
                    """{"results":[
                        {"kind":"podcast","collectionId":1,"collectionName":"A","feedUrl":"https://a.example/f"},
                        {"kind":"podcast","collectionId":2,"collectionName":"B"},
                        {"kind":"podcast","collectionId":3,"collectionName":"C","feedUrl":"https://c.example/f"}]}"""
                },
            )
        }, "ua")
        assertEquals(listOf("C", "A"), charts.top("DE", 3).map { it.title })
        assertEquals("https://rss.marketingtools.apple.com/api/v2/de/podcasts/top/3/podcasts.json", urls[0])
        assertEquals("https://itunes.apple.com/lookup?id=3,1,2&entity=podcast&country=de", urls[1])
    }

    @Test
    fun anOddCountryFallsBackToTheUsChart() = runTest {
        val urls = mutableListOf<String>()
        AppleCharts({ url, _ ->
            urls += url
            HttpResponse(200, """{"feed":{"results":[]}}""")
        }, "ua").top("../", 5)
        assertEquals(listOf("https://rss.marketingtools.apple.com/api/v2/us/podcasts/top/5/podcasts.json"), urls)
    }

    @Test
    fun htmlEntitiesInDirectoryTextAreDecoded() {
        assertEquals(
            "Patmore's Potcast & Co – Folge 1 😀",
            HtmlText.decode("Patmore&#039;s Potcast &amp; Co &ndash; Folge 1 &#x1F600;"),
        )
        assertEquals("&unknown; bleibt", HtmlText.decode("&unknown; bleibt"))
    }
}
