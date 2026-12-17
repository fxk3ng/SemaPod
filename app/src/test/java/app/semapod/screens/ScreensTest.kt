/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.semapod.feature.transcript.TranscriptScreen
import app.semapod.player.library.RefreshPreferences
import app.semapod.player.playback.VoiceMode
import app.semapod.sema.data.playback.QueuedEpisode
import app.semapod.sema.data.playback.SpeakerSoundEntity
import app.semapod.ui.episodes.CalendarState
import app.semapod.ui.episodes.DayReleases
import app.semapod.ui.episodes.EpisodeActions
import app.semapod.ui.episodes.EpisodeFilter
import app.semapod.ui.episodes.EpisodeScreen
import app.semapod.ui.episodes.EpisodesScreen
import app.semapod.ui.episodes.ReleaseCalendarScreen
import app.semapod.ui.episodes.ReleaseMonth
import app.semapod.ui.library.LibraryLayout
import app.semapod.ui.library.LibraryScreen
import app.semapod.ui.library.LibraryView
import app.semapod.ui.library.PodcastActions
import app.semapod.ui.library.PodcastItemActions
import app.semapod.ui.library.PodcastPage
import app.semapod.ui.library.PodcastScreen
import app.semapod.ui.player.AnalysisReady
import app.semapod.ui.player.AudioSheetContent
import app.semapod.ui.player.MiniPlayer
import app.semapod.ui.player.PlayerActions
import app.semapod.ui.player.PlayerScreen
import app.semapod.ui.player.QueueScreen
import app.semapod.ui.player.VoiceLane
import app.semapod.ui.player.VoicePreset
import app.semapod.ui.player.VoicesContent
import app.semapod.ui.settings.SettingsPage
import app.semapod.ui.settings.SettingsScreen
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.YearMonth

/**
 * S1-21: every main screen, light and dark, as PNG in app/build/screens (run with -Pscreens). Without it, each screen
 * is only checked for accessibility (S5-36).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class ScreensTest(private val dark: Boolean) {
    @get:Rule val compose = createComposeRule()

    /** Dark shows nothing new to the accessibility check; its pictures are made only on request. */
    @Before fun only() {
        if (dark) assumeScreens()
    }

    @Test
    fun library() = compose.render("library-list", dark) {
        LibraryScreen(
            subscriptions = Samples.podcasts,
            layout = LibraryLayout(),
            onLayout = {},
            refreshing = false,
            busy = false,
            snackbar = remember { SnackbarHostState() },
            onRefresh = {},
            onSubscribe = { _, _ -> },
            itemActions = PodcastItemActions(),
        )
    }

    @Test
    fun libraryGrid() = compose.render("library-grid", dark) {
        LibraryScreen(
            subscriptions = Samples.podcasts,
            layout = LibraryLayout(view = LibraryView.GRID),
            onLayout = {},
            refreshing = false,
            busy = false,
            snackbar = remember { SnackbarHostState() },
            onRefresh = {},
            onSubscribe = { _, _ -> },
            itemActions = PodcastItemActions(),
        )
    }

    @Test
    fun libraryJournal() = compose.render("library-journal", dark) {
        LibraryScreen(
            subscriptions = podcastsWithCategories,
            layout = LibraryLayout(view = LibraryView.JOURNAL),
            onLayout = {},
            refreshing = false,
            busy = false,
            snackbar = remember { SnackbarHostState() },
            onRefresh = {},
            onSubscribe = { _, _ -> },
            itemActions = PodcastItemActions(),
            journal = JournalSamples.page,
        )
    }

    @Test
    fun libraryByRecencyAndCategory() = compose.render("library-list-categories", dark) {
        LibraryScreen(
            subscriptions = podcastsWithCategories,
            layout = LibraryLayout(),
            onLayout = {},
            refreshing = false,
            busy = false,
            snackbar = remember { SnackbarHostState() },
            onRefresh = {},
            onSubscribe = { _, _ -> },
            itemActions = PodcastItemActions(),
        )
    }

    @Test
    fun episodes() = compose.render("episodes-new", dark) {
        EpisodesScreen(
            EpisodeFilter.NEW,
            EpisodeSamples.list,
            playingEpisodeId = 2,
            actions = EpisodeActions(),
            onFilter = {},
        )
    }

    @Test
    fun calendar() = compose.render("episodes-calendar", dark) {
        val today = LocalDate.of(2026, 12, 12)
        val month = YearMonth.from(today)
        val counts = (1..today.dayOfMonth).filter { it % 4 != 1 }.associate { month.atDay(it) to it % 5 + 1 }
        val shown = month.atDay(10)
        androidx.compose.material3.Surface {
            EpisodesScreen(EpisodeFilter.CALENDAR, null, 2, EpisodeActions(), onFilter = {}, calendar = {
                ReleaseCalendarScreen(
                    CalendarState(ReleaseMonth(month, counts), today, shown, month.minusYears(3)..month),
                    DayReleases(shown, EpisodeSamples.list.take(3)),
                    playingEpisodeId = 2,
                    actions = EpisodeActions(),
                    onMonth = {},
                    onDay = {},
                    onToday = {},
                )
            })
        }
    }

    @Test
    fun episode() = compose.render("episode-page", dark) {
        val row = EpisodeSamples.row(
            4,
            "Schlaflos durch die Nacht (Spezial mit Jonas Winterfeld)",
            "Medienmagazin",
            3.0,
            71,
            positionMin = 22,
            favorite = true,
            notes = EpisodeSamples.NOTES,
        )
        EpisodeScreen(row, playing = false, actions = EpisodeActions(), onBack = {})
    }

    @Test
    fun podcast() = compose.render("podcast-page", dark) {
        PodcastScreen(
            PodcastPage(
                title = "Ridge Talk",
                author = "Anna Beispiel",
                imageUrl = "https://img/1",
                description = "Two friends, one rope, and every pass in the Alps. A weekly show about walking " +
                    "high and slow: routes, huts, weather and the people you meet up there.",
                support = listOf(app.semapod.sema.core.publisher.SupportLink("https://ridge.example.org/support")),
                recommended = recommendedPodcasts,
                license = "cc-by-4.0",
                licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
                episodes = EpisodeSamples.list.map { it.copy(podcastTitle = "Ridge Talk") },
                playingEpisodeId = 2,
            ),
            EpisodeActions(),
            PodcastActions(),
            onBack = {},
        )
    }

    @Test
    fun recommendedPodcasts() = compose.render("podcast-recommended", dark) {
        val first = recommendedPodcasts.first().feedUrl
        androidx.compose.material3.Surface {
            app.semapod.ui.library.RecommendedList(
                recommendedPodcasts,
                mapOf(
                    first to
                        app.semapod.player.library.PodcastHead(first, "Valley Voices", "Ida Beispiel", "https://img/3"),
                ),
                onPreview = {},
            )
        }
    }

    private val recommendedPodcasts = listOf(
        app.semapod.sema.core.publisher.RecommendedPodcast("https://feeds.example.org/valley.xml"),
        app.semapod.sema.core.publisher.RecommendedPodcast("https://feeds.example.org/huts.xml", "Hut Book"),
        app.semapod.sema.core.publisher.RecommendedPodcast("https://pods.example.org/x.xml"),
    )

    @Test
    fun podcastPreview() = compose.render("podcast-preview", dark) {
        val feed = app.semapod.player.feed.FeedParser.parse(
            """<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
            <title>Valley Voices</title><itunes:author>Ida Beispiel</itunes:author>
            <description>Stories from the villages below the passes.</description>
            <item><title>The last ferry</title><description>Who still crosses the lake in winter?</description>
            <itunes:duration>2710</itunes:duration><guid>1</guid><pubDate>Mon, 07 Dec 2026 05:00:00 GMT</pubDate></item>
            <item><title>A bakery at 2,000 metres</title><description>Bread rises faster up here.</description>
            <itunes:duration>1984</itunes:duration><guid>2</guid><pubDate>Mon, 30 Nov 2026 05:00:00 GMT</pubDate></item>
            </channel></rss>""",
        ).feed
        app.semapod.ui.preview.PodcastPreviewScreen(app.semapod.ui.preview.PreviewState.Shown(feed), {}, {}, {})
    }

    @Test
    fun player() = compose.render("player", dark) {
        PlayerScreen(
            PlayerSamples.state,
            PlayerSamples.content,
            PlayerActions(),
            onClose = {},
            onOpenQueue = {},
        )
    }

    @Test
    fun audioSheet() = compose.render("player-audio", dark) {
        androidx.compose.material3.Surface {
            AudioSheetContent(
                PlayerSamples.state.copy(voiceMode = VoiceMode.BOOST, duckMusic = true, enhanceSpeech = true),
                AnalysisReady(loudness = true, ads = true, music = true),
                PlayerActions(),
            )
        }
    }

    @Test
    fun voices() = compose.render("player-voices", dark) {
        val min = 60_000L
        androidx.compose.material3.Surface {
            VoicesContent(
                PlayerSamples.state,
                listOf(
                    VoiceLane(
                        "S1",
                        "Stefan Beispiel",
                        listOf(
                            0 * min..9 * min,
                            14 * min..19 * min,
                            33 * min..36 * min,
                            60 * min..71 * min,
                        ),
                        -17.6,
                        -16.0,
                        SpeakerSoundEntity(1, "Stefan Beispiel"),
                    ),
                    VoiceLane(
                        "S2",
                        null,
                        listOf(9 * min..14 * min, 19 * min..33 * min, 36 * min..60 * min),
                        -27.9,
                        -14.5,
                        VoicePreset.REMOTE_MIC.on(SpeakerSoundEntity(1, "#4/S2", trimDb = 1.5f)),
                    ),
                ),
                PlayerActions(),
                onSave = {},
                opened = "S2",
            )
        }
    }

    @Test
    fun clipEditor() = compose.render("clip-editor", dark) {
        val source = app.semapod.feature.clips.ClipSource(
            4,
            "Folge 12: Sauerteig",
            "Backstube",
            null,
            "https://example.org/12.mp3",
            null,
            600_000,
        )
        app.semapod.feature.clips.ClipEditorScreen(
            app.semapod.feature.clips.ClipData(
                source,
                ads = listOf(app.semapod.feature.clips.ClipRange(70_000, 80_000)),
                sound = app.semapod.sema.dsp.SoundChoice(null, true, false, app.semapod.sema.dsp.VoiceProfile.BOOST),
            ),
            app.semapod.feature.clips.ClipRange(60_000, 90_000),
            null,
            onDownload = {},
            onBack = {},
        )
    }

    @Test
    fun clips() = compose.render("clips", dark) {
        fun row(id: Long, title: String, tags: String, note: String) = app.semapod.sema.data.playback.ClipRow(
            app.semapod.sema.data.playback.ClipEntity(id, 4, id * 400_000, id * 400_000 + 36_000, title, note, tags),
            episodeTitle = "Folge 12: Sauerteig",
            podcastTitle = "Backstube",
            imageUrl = null,
            guid = "g",
            link = null,
            audioUrl = null,
            durationMs = 3_600_000,
        )
        val rows = listOf(
            row(1, "Warum Roggen mehr Wasser braucht", "Roggen,Teig", "Für das Rezept am Samstag"),
            row(2, "Ofen vorheizen", "", ""),
        )
        app.semapod.ui.clips.ClipsScreen(rows, app.semapod.ui.clips.ClipsActions())
    }

    @Test
    fun person() = compose.render("person", dark) {
        app.semapod.ui.people.PersonPage(
            app.semapod.ui.people.PersonPageState(
                person = app.semapod.ui.people.PersonView(
                    nameKey = "ben krug",
                    name = "Ben Krug",
                    host = false,
                    qid = null,
                    description = "Bäcker und Autor",
                    extract = null,
                    imageUrl = null,
                    pageUrl = null,
                    options = emptyList(),
                ),
                appearances = listOf(
                    app.semapod.sema.data.people.PersonAppearance(2, "Folge 3: Hefe", "Backstube", 0),
                ),
                spoken = app.semapod.sema.core.people.SpokenPart(
                    talkMs = 34 * 60_000L,
                    totalMs = 58 * 60_000L,
                    topics = listOf(
                        app.semapod.sema.core.people.SpokenTopic("Warum Roggen mehr Wasser braucht", 754_000, 420_000),
                        app.semapod.sema.core.people.SpokenTopic("Der Ofen zu Hause", 1_900_000, 300_000),
                    ),
                    quotes = listOf(
                        app.semapod.sema.core.sem.KeyQuote(
                            900_000,
                            905_000,
                            "S1",
                            "Ein Teig verzeiht viel.",
                        ),
                    ),
                ),
                talk = mapOf(1L to 2_040_000L, 2L to 1_560_000L),
                loaded = true,
            ),
            app.semapod.ui.people.PersonPageActions({}, {}, {}),
            onChoose = {},
            onSubscribe = {},
        )
    }

    @Test
    fun today() = compose.render("today", dark) {
        val min = 60_000L
        val evening = List(7 * 24) { i -> if (i % 24 in 17..19) (i / 24 + 1) * 7 * min else 0L }
        androidx.compose.material3.Surface {
            app.semapod.ui.today.TodayScreen(
                app.semapod.ui.today.TodayState(
                    chapters = listOf("Warum Roggen mehr Wasser braucht", "Der Ofen zu Hause", "Hefe").mapIndexed {
                            i,
                            t,
                        ->
                        app.semapod.ui.today.TodayChapter(
                            app.semapod.sema.core.listening.PlannedChapter(i + 1L, t, 0, (6 + i) * min),
                            "Backstube",
                            null,
                        )
                    },
                    usualMs = 25 * min,
                    saved = app.semapod.sema.core.listening.Saved(140 * min, 25 * min, 48 * min),
                    rhythm = app.semapod.sema.core.listening.Rhythm(evening),
                    recap = app.semapod.sema.core.listening.Recap(
                        listOf(20 * min, 0, 45 * min, 70 * min, 12 * min, 33 * min, 25 * min),
                        205 * min,
                        150 * min,
                        31 * min,
                        listOf(1L to 100 * min, 2L to 105 * min),
                    ),
                    topShow = "Backstube",
                    loaded = true,
                ),
                app.semapod.ui.today.TodayActions(),
                {},
            )
        }
    }

    @Test
    fun ask() = compose.render("ask", dark) {
        val rye = app.semapod.sema.core.ask.Passage(7, "Warum Roggen mehr Wasser braucht", 90_000, "")
        val mail = app.semapod.sema.core.ask.Passage(8, "Hörerpost", 5_000, "")
        androidx.compose.material3.Surface {
            app.semapod.ui.today.AskCard(
                app.semapod.ui.today.AskState(
                    "Wieviel Wasser braucht Roggen?",
                    answer = app.semapod.sema.core.ask.LibraryAnswer(
                        "Roggen bindet mehr Wasser als Weizen, darum darf der Teig weicher sein.",
                        listOf(rye),
                        listOf(mail),
                    ),
                    shows = mapOf(7L to "Backstube", 8L to "Backstube"),
                ),
                {},
                app.semapod.ui.today.TodayActions(),
            )
        }
    }

    @Test
    fun todayLower() = compose.render("today-lower", dark) {
        val min = 60_000L
        val cells = List(7 * 24) { i ->
            val (day, hour) = i / 24 to i % 24
            when (hour) {
                7, 8 -> if (day < 5) (day + 4) * 6 * min else 0L
                in 17..19 -> (20 - hour) * (day + 2) * 4 * min
                22 -> 2 * min
                else -> 0L
            }
        }
        androidx.compose.material3.Surface {
            androidx.compose.foundation.layout.Column {
                app.semapod.ui.today.RhythmCard(app.semapod.sema.core.listening.Rhythm(cells))
                app.semapod.ui.today.PeopleCard(
                    listOf(
                        app.semapod.ui.today.HeardPerson("Anna Berg", "anna berg", 12, 340 * min, 1),
                        app.semapod.ui.today.HeardPerson("Ben Krug", "ben krug", 1, 34 * min, null),
                    ),
                    app.semapod.ui.today.TodayActions(),
                )
                app.semapod.ui.today.ClipsCard(emptyList(), app.semapod.ui.today.TodayActions())
            }
        }
    }

    @Test
    fun miniPlayer() = compose.render("mini-player", dark) {
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.fillMaxSize(),
            contentAlignment = androidx.compose.ui.Alignment.BottomCenter,
        ) { MiniPlayer(PlayerSamples.state, PlayerActions(), onOpen = {}) }
    }

    @Test
    fun queue() = compose.render("queue", dark) {
        QueueScreen(
            listOf(
                QueuedEpisode(
                    2,
                    0,
                    "Wie der Regenmacher die Stadt verändert",
                    "Das Wetter von morgen",
                    "https://audio/3",
                    2280,
                    imageUrl = "https://img/3",
                ),
                QueuedEpisode(
                    3,
                    1,
                    "Ep. 214: Crossing the Col in Winter",
                    "Ridge Talk",
                    "https://audio/4",
                    3840,
                    imageUrl = "https://img/4",
                ),
                QueuedEpisode(
                    6,
                    2,
                    "Why the Sky Is Blue (and Sunsets Are Red)",
                    "Late Night Physics",
                    "https://audio/7",
                    1740,
                    imageUrl = "https://img/7",
                ),
            ),
            currentEpisodeId = 2,
            actions = PlayerActions(),
            onBack = {},
        )
    }

    @Test
    fun settings() = compose.render("settings", dark) {
        SettingsScreen(RefreshPreferences(), remember { SnackbarHostState() }, {}, {}, {}, {}, {})
    }

    @Test
    fun settingsPage() = compose.render("settings-subscriptions", dark) {
        SettingsScreen(
            RefreshPreferences(),
            remember { SnackbarHostState() },
            {},
            {},
            {},
            {},
            {},
            page = SettingsPage.SUBSCRIPTIONS,
        )
    }

    @Test
    fun tuning() = compose.render("settings-tuning", dark) { Tuning(advanced = false) }

    @Test
    @Config(qualifiers = "w411dp-h1400dp-xhdpi") // all values on one picture
    fun tuningAdvanced() = compose.render("settings-tuning-advanced", dark) { Tuning(advanced = true) }

    @androidx.compose.runtime.Composable
    private fun Tuning(advanced: Boolean) {
        val basic = app.semapod.analysis.TuningChoice()
        androidx.compose.material3.Surface {
            app.semapod.ui.settings.TuningSection(
                if (advanced) basic.copy(custom = basic.tuning) else basic,
                {},
                {},
                {},
            )
        }
    }

    @Test
    fun models() = compose.render("models", dark) {
        val de = app.semapod.ai.api.LanguageTag.of("de")
        val en = app.semapod.ai.api.LanguageTag.of("en")
        val missing = app.semapod.ai.api.ModelState.DOWNLOADABLE
        androidx.compose.material3.Surface {
            app.semapod.ui.settings.ModelsSection(
                app.semapod.ui.settings.ModelsState(
                    listOf(
                        app.semapod.ui.settings.ModelRow(de, app.semapod.ai.api.ModelState.READY),
                        app.semapod.ui.settings.ModelRow(
                            en,
                            missing,
                            app.semapod.ai.api.ModelProgress.Running(48_000_000, 130_000_000),
                        ),
                        app.semapod.ui.settings.ModelRow(null, missing),
                    ),
                    app.semapod.ui.settings.StorageUse(1_900_000_000, 310_000_000, 84_000_000, 140_000_000),
                ),
                {},
                {},
            )
        }
    }

    @Test
    fun transcript() = compose.render("transcript", dark) {
        TranscriptScreen(
            data = TranscriptSamples.data,
            positionMs = 95_000,
            onSeek = {},
            onChaptersChange = {},
            onBack = {},
            durationMs = 4_260_000,
        )
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun modes() = listOf(arrayOf<Any>(false), arrayOf<Any>(true))
    }
}
