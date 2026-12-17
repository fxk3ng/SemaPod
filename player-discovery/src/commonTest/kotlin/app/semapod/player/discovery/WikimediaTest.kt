/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Responses in the shape Wikidata and Wikipedia return them (trimmed); no live calls. */
class WikimediaTest {
    @Test
    fun searchAsksForHumansOnlyAndSendsNothingButTheName() = runTest {
        val urls = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()
        val wiki = Wikimedia({ url, h ->
            urls += url
            headers += h
            HttpResponse(
                200,
                """{"batchcomplete":true,"query":{"searchinfo":{"totalhits":2},"search":[
                    {"ns":0,"title":"Q900001","pageid":2248716},{"ns":0,"title":"Q99999999","pageid":1},
                    {"ns":0,"title":"Property:P31","pageid":2}]}}""",
            )
        }, "SemaPod/1.0")
        assertEquals(listOf("Q900001", "Q99999999"), wiki.searchHumans("Jonas Winterfeld"))
        assertEquals(
            "https://www.wikidata.org/w/api.php?action=query&list=search&srnamespace=0&srlimit=5&format=json" +
                "&formatversion=2&srsearch=Jonas%20Winterfeld%20haswbstatement%3AP31%3DQ5",
            urls.single(),
        )
        assertEquals(mapOf("User-Agent" to "SemaPod/1.0", "Accept" to "application/json"), headers.single())
    }

    @Test
    fun entitiesKeepLabelsAliasesDescriptionsAndArticleTitles() = runTest {
        val wiki = Wikimedia({ url, _ ->
            assertTrue("ids=Q900001%7CQ1&languages=de%7Cen" in url, url)
            HttpResponse(
                200,
                """{"entities":{
                  "Q900001":{"type":"item","id":"Q900001",
                    "labels":{"de":{"language":"de","value":"Jonas Winterfeld"}},
                    "aliases":{"en":[{"language":"en","value":"Niggi"}]},
                    "descriptions":{"de":{"language":"de","value":"deutscher Journalist"},
                                    "en":{"language":"en","value":"German journalist"}},
                    "sitelinks":{"dewiki":{"site":"dewiki","title":"Jonas Winterfeld","badges":[]}}},
                  "Q1":{"id":"Q1","missing":""}},"success":1}""",
            )
        }, "ua")
        val e = wiki.entities(listOf("Q900001", "Q1", "not-an-id"), listOf("de", "en", "../"))
        assertEquals(1, e.size)
        assertEquals("Jonas Winterfeld", e[0].labels["de"])
        assertEquals(listOf("Niggi"), e[0].aliases["en"])
        assertEquals("German journalist", e[0].descriptions["en"])
        assertEquals(mapOf("dewiki" to "Jonas Winterfeld"), e[0].sitelinks)
    }

    @Test
    fun summaryTakesTheLeadAndImageAndSkipsDisambiguations() = runTest {
        val urls = mutableListOf<String>()
        val wiki = Wikimedia({ url, _ ->
            urls += url
            when {
                "Mehrdeutig" in url -> HttpResponse(200, """{"type":"disambiguation","title":"Mehrdeutig"}""")

                "Fehlt" in url -> HttpResponse(
                    404,
                    """{"type":"https://mediawiki.org/wiki/HyperSwitch/errors/not_found"}""",
                )

                else -> HttpResponse(
                    200,
                    """{"type":"standard","title":"Jonas Winterfeld","description":"deutscher Journalist",
                    "extract":"Jonas Winterfeld ist ein deutscher Journalist.",
                    "thumbnail":{"source":"https://upload.wikimedia.org/x/320px-SN.jpg","width":320,"height":400},
                    "content_urls":{"desktop":{"page":"https://de.wikipedia.org/wiki/Jonas_Winterfeld"},
                                    "mobile":{"page":"https://de.m.wikipedia.org/wiki/Jonas_Winterfeld"}}}""",
                )
            }
        }, "ua")
        val s = wiki.summary("de", "Jonas Winterfeld")!!
        assertEquals("https://de.wikipedia.org/api/rest_v1/page/summary/Jonas_Winterfeld?redirect=true", urls[0])
        assertEquals("Jonas Winterfeld ist ein deutscher Journalist.", s.extract)
        assertEquals("https://upload.wikimedia.org/x/320px-SN.jpg", s.thumbnailUrl)
        assertEquals("https://de.m.wikipedia.org/wiki/Jonas_Winterfeld", s.pageUrl)
        assertNull(wiki.summary("de", "Mehrdeutig"))
        assertNull(wiki.summary("de", "Fehlt"))
        assertNull(wiki.summary("de.evil.example/", "X"))
        assertEquals(3, urls.size)
    }

    @Test
    fun aShowsItemIsSearchedAsAPodcastAndItsPresentersRead() = runTest {
        val urls = mutableListOf<String>()
        val wiki = Wikimedia({ url, _ ->
            urls += url
            if ("list=search" in url) {
                HttpResponse(200, """{"query":{"search":[{"ns":0,"title":"Q900007"}]}}""")
            } else {
                HttpResponse(
                    200,
                    """{"entities":{"Q900007":{"id":"Q900007",
                      "labels":{"de":{"language":"de","value":"Die Neuen Zeitreisen"}},
                      "claims":{
                        "P31":[{"mainsnak":{"datavalue":{"value":{"id":"Q24634210"},"type":"wikibase-entityid"}}}],
                        "P371":[{"mainsnak":{"datavalue":{"value":{"id":"Q900006"},"type":"wikibase-entityid"}}},
                                {"mainsnak":{"datavalue":{"value":{"id":"Q900002"},"type":"wikibase-entityid"}}},
                                {"mainsnak":{"snaktype":"novalue"}}],
                        "P571":[{"mainsnak":{"datavalue":{"value":{"time":"+2020"},"type":"time"}}}]}}}}""",
                )
            }
        }, "ua")
        assertEquals(listOf("Q900007"), wiki.search("Die Neuen Zeitreisen", "Q24634210"))
        assertTrue(urls[0].endsWith("srsearch=Die%20Neuen%20Zeitreisen%20haswbstatement%3AP31%3DQ24634210"), urls[0])
        val c = wiki.claims(listOf("Q900007"), listOf("P371", "P571"), listOf("de", "en")).single()
        assertEquals("Die Neuen Zeitreisen", c.labels["de"])
        assertEquals(listOf("Q900006", "Q900002"), c.claims["P371"])
        assertEquals(emptyList(), c.claims["P571"]) // a date, not an item
        assertNull(c.claims["P31"]) // not asked for
        assertTrue("props=labels%7Cclaims&ids=Q900007&languages=de%7Cen" in urls[1], urls[1])
        assertEquals(emptyList(), wiki.search("x", "not-an-id"))
    }

    @Test
    fun articlesNamingBothPeopleComeBackAsWikidataIds() = runTest {
        val urls = mutableListOf<String>()
        val wiki = Wikimedia({ url, _ ->
            urls += url
            HttpResponse(
                200,
                """{"batchcomplete":true,"query":{"pages":[
                  {"pageid":1,"ns":0,"title":"Stefan Kunze (Soziologe)","pageprops":{"wikibase_item":"Q900002"}},
                  {"pageid":2,"ns":0,"title":"Wolfram M. Seidel","pageprops":{"wikibase_item":"Q900006"}},
                  {"pageid":3,"ns":0,"title":"Ohne Item"}]}}""",
            )
        }, "ua")
        assertEquals(
            listOf("Q900002", "Q900006"),
            wiki.articlesMentioning("de", listOf("Stefan Kunze", "Wolfram M. \"Seidel\"")),
        )
        val url = urls.single()
        assertTrue(url.startsWith("https://de.wikipedia.org/w/api.php?action=query&format=json"), url)
        assertTrue(url.endsWith("gsrsearch=%22Stefan%20Kunze%22%20%22Wolfram%20M.%20Seidel%22"), url)
        assertEquals(emptyList(), wiki.articlesMentioning("de", listOf("Stefan Kunze")))
        assertEquals(emptyList(), wiki.articlesMentioning("../", listOf("a", "b")))
        assertEquals(1, urls.size)
    }

    /** S5-53: "maxlag" comes with HTTP 200; read as an answer it would say that nobody has that name. */
    @Test
    fun anApiErrorIsTriedOnceMoreAndNeverReadAsNobody() = runTest {
        val answers = mutableListOf("""{"error":{"code":"maxlag"}}""", """{"query":{"search":[{"title":"Q1"}]}}""")
        assertEquals(
            listOf("Q1"),
            Wikimedia({ _, _ ->
                HttpResponse(200, answers.removeAt(0))
            }, "ua").searchHumans("x"),
        )
        val down = Wikimedia({ _, _ -> HttpResponse(200, """{"error":{"code":"maxlag"}}""") }, "ua")
        val e = assertFailsWith<PodcastIndexException> { down.searchHumans("x") }
        assertEquals(PodcastIndexException.Kind.RATE_LIMITED, e.kind)
    }

    /** S5-58: after ten requests in a minute Wikidata says how long to wait. */
    @Test
    fun waitsAsLongAsTheServerAsks() = runTest {
        val answers = mutableListOf(
            HttpResponse(429, "", retryAfterS = 40),
            HttpResponse(200, """{"query":{"search":[{"title":"Q1"}]}}"""),
        )
        assertEquals(listOf("Q1"), Wikimedia({ _, _ -> answers.removeAt(0) }, "ua").searchHumans("x"))
        assertEquals(41_000L, testScheduler.currentTime)
        var asked = 0
        val closed = Wikimedia({ _, _ -> HttpResponse(429, "", retryAfterS = 3_600).also { asked++ } }, "ua")
        assertFailsWith<PodcastIndexException> { closed.searchHumans("x") }
        assertEquals(1, asked)
    }

    @Test
    fun onlyAMissingArticleIsNoArticle() = runTest {
        assertNull(Wikimedia({ _, _ -> HttpResponse(404, "{}") }, "ua").summary("de", "Nobody"))
        assertFailsWith<PodcastIndexException> {
            Wikimedia({ _, _ -> HttpResponse(503, "") }, "ua").summary("de", "Somebody")
        }
    }
}
