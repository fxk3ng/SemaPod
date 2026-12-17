/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S5-19/20: responses in the shapes the services returned on 2026-12-10 (trimmed); no live calls. */
class PersonSourcesTest {
    private fun answering(vararg routes: Pair<String, String>, seen: MutableList<String> = mutableListOf()) =
        HttpTransport { url, _ ->
            seen += url
            val body = routes.firstOrNull { (part, _) -> part in url }?.second
            if (body == null) HttpResponse(404, "{}") else HttpResponse(200, body)
        }

    @Test
    fun profileResolvesFactsToLabelsAndKeepsTheOtherSourcesIds() = runTest {
        val urls = mutableListOf<String>()
        val wiki = WikiProfiles(
            answering(
                "props=claims" to """{"entities":{"Q1079331":{"claims":{
                  "P569":[{"rank":"normal","mainsnak":{"datavalue":{"value":{"time":"+1972-06-12T00:00:00Z","precision":11}}}},
                          {"rank":"deprecated","mainsnak":{"datavalue":{"value":{"time":"+1972-01-01T00:00:00Z","precision":9}}}}],
                  "P19":[{"rank":"normal","mainsnak":{"datavalue":{"value":{"id":"Q4185"}}}}],
                  "P106":[{"rank":"normal","mainsnak":{"datavalue":{"value":{"id":"Q15634281"}}}}],
                  "P856":[{"rank":"normal","mainsnak":{"datavalue":{"value":"https://example.org/drosten"}}}],
                  "P496":[{"rank":"normal","mainsnak":{"datavalue":{"value":"0000-0001-7923-0519"}}}]}}}}""",
                "props=labels" to """{"entities":{"Q4185":{"labels":{"de":{"value":"Lingen (Ems)"}}},
                  "Q15634281":{"labels":{"en":{"value":"virologist"}}}}}""",
                seen = urls,
            ),
            "ua",
        )
        val p = wiki.profile("Q1079331", listOf("de", "en"))!!
        assertEquals("1972-06-12", p.facts.born)
        assertEquals("Lingen (Ems)", p.facts.birthPlace)
        assertEquals(listOf("virologist"), p.facts.occupations)
        assertEquals("https://example.org/drosten", p.facts.website)
        assertEquals("0000-0001-7923-0519", p.orcid)
        assertNull(p.openLibraryId)
        assertEquals(2, urls.size)
    }

    @Test
    fun introIsTheWholeLeadAsPlainText() = runTest {
        val page = """{"query":{"pages":[{"title":"Christian Drosten",""" +
            """"extract":"Christian Drosten ist ein Virologe.\nEr leitet …"}]}}"""
        val wiki = WikiProfiles(answering("prop=extracts" to page), "ua")
        assertEquals("Christian Drosten ist ein Virologe.\nEr leitet …", wiki.intro("de", "Christian Drosten"))
    }

    @Test
    fun booksResearchAndAlbumsByTheirIds() = runTest {
        val urls = mutableListOf<String>()
        val sources = PersonSources(
            answering(
                "/authors/OL4994768A/works.json" to """{"size":2,"entries":[
                    {"title":"Unterleuten","covers":[8231856],"first_publish_date":"2016"},
                    {"title":"Adler und Engel"}]}""",
                "/authors/orcid:0000-0001-7923-0519" to """{"id":"https://openalex.org/A5011461272","works_count":740,
                    "cited_by_count":134450,"summary_stats":{"h_index":139},
                    "last_known_institutions":[{"display_name":"Charité"}],"topics":[{"display_name":"Virology"}]}""",
                "/works?filter=author.id:A5011461272" to
                    """{"results":[{"title":"SARS-CoV-2 Cell Entry","publication_year":2020,""" +
                    """"cited_by_count":21606}]}""",
                "release-group?artist=5b11f4ce-a62d-471e-81fc-a69a8278c7da" to """{"release-groups":[
                    {"title":"In Utero","first-release-date":"1993-09-21"},
                    {"title":"Bleach","first-release-date":"1989-06-15"}]}""",
                seen = urls,
            ),
            "ua",
        )
        val books = sources.books("OL4994768A")
        assertEquals(listOf("Unterleuten", "Adler und Engel"), books.map { it.title })
        assertEquals("https://covers.openlibrary.org/b/id/8231856-M.jpg", books[0].coverUrl)
        assertEquals("2016", books[0].year)
        val r = sources.research("0000-0001-7923-0519", null)!!
        assertEquals(listOf("Charité"), r.institutions)
        assertEquals(139, r.hIndex)
        assertEquals(21606, r.topWorks.single().citations)
        assertEquals(
            listOf("Bleach", "In Utero"),
            sources.albums("5b11f4ce-a62d-471e-81fc-a69a8278c7da").map {
                it.title
            },
        )
        assertTrue(sources.books("../etc").isEmpty(), "ids are checked before anything goes out")
        assertNull(sources.research("nope", "nope"))
        assertTrue(urls.none { "etc" in it || "nope" in it })
    }

    @Test
    fun aPersonsShowsAreTheOnesNamingTheWholeName() {
        fun ep(feed: String, title: String, description: String? = null, author: String? = null, at: Long = 0) =
            IndexEpisode(
                id = at, title = title, guid = null, publishedEpochS = at, enclosureUrl = null, enclosureType = null,
                durationS = null, imageUrl = null, feedId = null, feedTitle = feed, feedUrl = "https://$feed.example/f",
                podcastGuid = null, description = description, feedAuthor = author,
            )
        val found = PersonAppearances.of(
            "Stefan Kunze",
            listOf(
                ep("aufgeweckt", "Folge 1", author = "Stefan Kunze und Timo Lenz", at = 1),
                ep("aufgeweckt", "Folge 2", author = "Stefan Kunze und Timo Lenz", at = 2),
                ep("zeitreisen", "Mit Stefan Kunze über Medien", at = 3),
                ep("recruiting", "Stefan erklärt", description = "Gast: Anna Kunze"),
                ep("munich", "Gespräch", description = "mit STEFAN KÜNZE? nein: Stefan  Kunze!"),
            ),
        ).shows
        assertEquals(
            listOf("aufgeweckt", "munich", "zeitreisen"),
            found.map { it.feedTitle }.let {
                listOf(it[0]) +
                    it.drop(1).sorted()
            },
        )
        assertTrue(found.first { it.feedTitle == "aufgeweckt" }.hosts)
        assertEquals(false, found.first { it.feedTitle == "zeitreisen" }.hosts)
        assertEquals("Folge 2", found.first { it.feedTitle == "aufgeweckt" }.latestTitle)
        assertEquals("muenchen strasse", PersonAppearances.fold("Münchén-Straße"))
    }
}
