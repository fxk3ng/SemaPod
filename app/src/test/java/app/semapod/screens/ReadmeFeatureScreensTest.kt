/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.semapod.R
import app.semapod.analysis.TuningChoice
import app.semapod.feature.transcript.LibrarySearchScreen
import app.semapod.feature.transcript.LibrarySearchState
import app.semapod.feature.transcript.SearchResultItem
import app.semapod.player.playback.VoiceMode
import app.semapod.sema.core.people.SpokenPart
import app.semapod.sema.core.people.SpokenTopic
import app.semapod.sema.core.search.ChapterCard
import app.semapod.sema.core.search.MatchKind
import app.semapod.sema.core.search.Snippet
import app.semapod.sema.core.sem.KeyQuote
import app.semapod.sema.data.library.JournalRow
import app.semapod.sema.data.library.PodcastWithCount
import app.semapod.sema.data.people.PersonAppearance
import app.semapod.ui.library.Journal
import app.semapod.ui.library.JournalPeriod
import app.semapod.ui.library.LibraryLayout
import app.semapod.ui.library.LibraryScreen
import app.semapod.ui.library.LibraryView
import app.semapod.ui.library.PodcastItemActions
import app.semapod.ui.people.PersonPage
import app.semapod.ui.people.PersonPageActions
import app.semapod.ui.people.PersonPageState
import app.semapod.ui.people.PersonView
import app.semapod.ui.player.AnalysisReady
import app.semapod.ui.player.AudioSheetContent
import app.semapod.ui.player.PlayerActions
import app.semapod.ui.player.PlayerScreen
import app.semapod.ui.search.SearchType
import app.semapod.ui.search.SearchTypeChips
import app.semapod.ui.search.SpokenByChip
import app.semapod.ui.settings.AppearancePage
import app.semapod.ui.settings.TuningSection
import app.semapod.ui.theme.AppTheme
import app.semapod.ui.theme.Appearance
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId

/** More of the README's screens, made like those of [ReadmeScreensTest]. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h840dp-xhdpi", sdk = [35])
class ReadmeFeatureScreensTest(private val dark: Boolean) {
    @get:Rule val compose = createComposeRule()

    @Before fun only() = assumeScreens()

    @Test
    fun journal() = compose.render("readme-journal", dark, art = drawnCovers) {
        LibraryScreen(
            subscriptions = shows,
            layout = LibraryLayout(view = LibraryView.JOURNAL),
            onLayout = {},
            refreshing = false,
            busy = false,
            snackbar = remember { SnackbarHostState() },
            onRefresh = {},
            onSubscribe = { _, _ -> },
            itemActions = PodcastItemActions(),
            journal = Journal.page(stories, JournalPeriod.WEEK, ZoneId.systemDefault()),
        )
    }

    @Test
    fun search() = compose.render("readme-search", dark, art = drawnCovers) {
        Surface(Modifier.fillMaxSize()) {
            LibrarySearchScreen(
                LibrarySearchState("avalanche risk", found, searched = true, semanticUsed = true),
                {},
                { _, _ -> },
                hint = stringResource(R.string.search_field_hint),
                transcriptsHeader = stringResource(R.string.search_section_transcripts),
                filters = {
                    SearchTypeChips(setOf(SearchType.TRANSCRIPTS), {}) { SpokenByChip(listOf("Ben Krug"), null, {}) }
                },
            )
        }
    }

    @Test
    fun person() = compose.render("readme-person", dark, art = drawnCovers) {
        PersonPage(guest, PersonPageActions({}, {}, {}), onChoose = {}, onSubscribe = {})
    }

    @Test
    fun audio() = compose.render("readme-audio", dark, art = drawnCovers) {
        Surface(Modifier.fillMaxSize()) {
            AudioSheetContent(
                ReadmeScreensTest.playing.copy(voiceMode = VoiceMode.BOOST, duckMusic = true, enhanceSpeech = true),
                AnalysisReady(loudness = true, ads = true, music = true),
                PlayerActions(),
            )
        }
    }

    @Test
    @Config(qualifiers = "w500dp-h1022dp-xhdpi")
    fun appearance() {
        val look = Appearance(look = AppTheme.NORDIC.look)
        compose.render("readme-appearance", dark, look, drawnCovers) {
            Surface(Modifier.fillMaxSize()) { Column { AppearancePage(look, {}) } }
        }
    }

    @Test
    @Config(qualifiers = "w500dp-h1022dp-xhdpi")
    fun tuning() = compose.render("readme-tuning", dark, art = drawnCovers) {
        val basic = TuningChoice()
        Surface(Modifier.fillMaxSize()) { TuningSection(basic.copy(custom = basic.tuning), {}, {}, {}) }
    }

    @Test
    fun magazine() = themed("magazine", AppTheme.MAGAZINE)

    @Test
    fun terminal() = themed("terminal", AppTheme.TERMINAL)

    private fun themed(name: String, theme: AppTheme) =
        compose.render("readme-theme-$name", dark, Appearance(look = theme.look), drawnCovers) {
            PlayerScreen(ReadmeScreensTest.playing, ReadmeScreensTest.content, PlayerActions(), {}, {})
        }

    companion object {
        private const val MIN = 60_000L
        private const val HOUR = 60 * MIN

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun modes() = listOf(arrayOf<Any>(false), arrayOf<Any>(true))

        private val shows = listOf("Ridge Talk", "Signal & Noise", "Late Night Physics", "The Slow Kitchen")
            .mapIndexed { i, title ->
                PodcastWithCount(
                    i + 1L, "https://e.org/$i", title, "Anna Berg", "cover/$i", 0, null, false, 40, 0,
                    listOf("Sports", "Arts", "Science", "Food")[i],
                )
            }

        private fun story(id: Long, hoursAgo: Long, title: String, show: String, category: String, text: String) =
            JournalRow(
                episodeId = id, podcastId = id, title = title,
                pubDateMs = System.currentTimeMillis() - hoursAgo * HOUR, durationS = 1_700 + id * 500,
                imageUrl = "cover/$id", summary = null, contentHtml = null, podcastTitle = show,
                podcastImageUrl = null, categories = category, aiSummary = text, aiTldr = null, completed = false,
                positionMs = null,
            )

        private val stories = listOf(
            story(
                4,
                1,
                "Crossing the Col in Winter, with Ben Krug",
                "Ridge Talk",
                "Sports",
                "Ben Krug crossed the pass alone in January. He explains how he reads the snow, why he turned around " +
                    "more often than he arrived, and what a night at the top sounds like.",
            ),
            story(
                3,
                1,
                "The Sound of an Empty Station",
                "Signal & Noise",
                "Arts",
                "Two recordists spend a night between the last train and the first.",
            ),
            story(
                1,
                1,
                "Why Sunsets Are Red",
                "Late Night Physics",
                "Science",
                "How far light travels through the air decides which colours arrive.",
            ),
            story(
                5,
                27,
                "Bread Needs Time",
                "The Slow Kitchen",
                "Food",
                "A baker on patience, and on dough that forgives a lot.",
            ),
        )

        private fun hit(
            episode: Long,
            chapter: String,
            atMs: Long,
            before: String,
            word: String,
            after: String,
            n: Int,
        ) = ChapterCard(
            episodeId = episode, chapterIndex = 1, chapterTitle = chapter, chapterStartMs = atMs - MIN, hitMs = atMs,
            snippet = "$before${Snippet.OPEN}$word${Snippet.CLOSE}$after",
            matches = if (n > 0) setOf(MatchKind.TEXT, MatchKind.MEANING) else setOf(MatchKind.MEANING),
            textHits = n, score = 0.03,
        )

        private val found = listOf(
            SearchResultItem(
                hit(
                    4,
                    "Reading the snow",
                    19 * MIN + 12_000,
                    "… and that is when the ",
                    "avalanche",
                    " risk goes up, usually two days after the wind has turned …",
                    6,
                ),
                "Crossing the Col in Winter, with Ben Krug",
                "Ridge Talk",
            ),
            SearchResultItem(
                ChapterCard(
                    8, 2, "When to turn around", 33 * MIN, 34 * MIN,
                    "The risks are the same every winter. When a slope looks steep, we wait a day.",
                    setOf(MatchKind.MEANING), 0, 0.02,
                ),
                "Hut Wardens Tell Stories",
                "Ridge Talk",
            ),
            SearchResultItem(
                hit(
                    9,
                    "Sand, sugar, snow",
                    11 * MIN + 40_000,
                    "A pile of sugar is a small ",
                    "avalanche",
                    " laboratory. You can watch it happen on the kitchen table …",
                    3,
                ),
                "Why Things Slide",
                "Late Night Physics",
            ),
            SearchResultItem(
                hit(
                    10,
                    "The quiet before",
                    41 * MIN,
                    "He recorded the minute before the ",
                    "avalanche",
                    ", and you hear nothing at all …",
                    1,
                ),
                "Field Recordings from the Alps",
                "Signal & Noise",
            ),
        )

        private val guest = PersonPageState(
            person = PersonView(
                nameKey = "ben krug", name = "Ben Krug", host = false, qid = null,
                description = "Mountain guide and author",
                extract = "Ben Krug is a mountain guide. He spent eleven winters as a hut warden and writes about " +
                    "snow, weather and the art of turning around in time.",
                imageUrl = null, pageUrl = null, options = emptyList(),
            ),
            appearances = listOf(
                PersonAppearance(2, "Hut Wardens Tell Stories", "Ridge Talk", 0),
                PersonAppearance(3, "Field Recordings from the Alps", "Signal & Noise", 0),
            ),
            spoken = SpokenPart(
                talkMs = 38 * MIN,
                totalMs = 62 * MIN,
                topics = listOf(
                    SpokenTopic("Reading the snow", 18 * MIN, 11 * MIN),
                    SpokenTopic("The night at the pass", 31 * MIN, 9 * MIN),
                ),
                quotes = listOf(KeyQuote(80_000, 90_000, "S2", "I turned around more often than I arrived.")),
            ),
            talk = mapOf(1L to 38 * MIN, 2L to 26 * MIN, 3L to 12 * MIN),
            loaded = true,
        )
    }
}
