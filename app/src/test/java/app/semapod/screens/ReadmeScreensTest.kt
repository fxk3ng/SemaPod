/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.semapod.ads.AdMark
import app.semapod.feature.clips.ClipData
import app.semapod.feature.clips.ClipEditorScreen
import app.semapod.feature.clips.ClipLine
import app.semapod.feature.clips.ClipRange
import app.semapod.feature.clips.ClipSource
import app.semapod.feature.transcript.TranscriptData
import app.semapod.feature.transcript.TranscriptLine
import app.semapod.feature.transcript.TranscriptScreen
import app.semapod.player.playback.PlayerUiState
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.playback.SpeakerSoundEntity
import app.semapod.ui.episodes.CalendarState
import app.semapod.ui.episodes.DayReleases
import app.semapod.ui.episodes.EpisodeActions
import app.semapod.ui.episodes.EpisodeFilter
import app.semapod.ui.episodes.EpisodesScreen
import app.semapod.ui.episodes.ReleaseCalendarScreen
import app.semapod.ui.episodes.ReleaseMonth
import app.semapod.ui.player.PlayerActions
import app.semapod.ui.player.PlayerContent
import app.semapod.ui.player.PlayerScreen
import app.semapod.ui.player.VoiceLane
import app.semapod.ui.player.VoicePreset
import app.semapod.ui.player.VoicesContent
import coil3.compose.AsyncImage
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
 * The README's screens with invented shows and drawn covers, light and dark, for checking a layout:
 * `./gradlew :app:testDebugUnitTest -Pscreens --tests '*ReadmeScreens*'` writes `app/build/screens/readme-*.png`. The
 * README itself shows real pictures from the showcase app (S5-76, `docs/showcase.md`).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h840dp-xhdpi", sdk = [35])
class ReadmeScreensTest(private val dark: Boolean) {
    @get:Rule val compose = createComposeRule()

    @Before fun only() = assumeScreens()

    @Test
    fun player() = compose.render("readme-player", dark, art = drawnCovers) {
        PlayerScreen(playing, content, PlayerActions(), onClose = {}, onOpenQueue = {})
    }

    @Test
    fun transcript() = compose.render("readme-transcript", dark, art = drawnCovers) {
        TranscriptScreen(transcript, 50_000, {}, {}, {}, durationMs = 64 * MIN)
    }

    @Test
    fun voices() = compose.render("readme-voices", dark, art = drawnCovers) {
        val anna = listOf(0 * MIN..9 * MIN, 14 * MIN..19 * MIN, 33 * MIN..36 * MIN, 55 * MIN..64 * MIN)
        val ben = listOf(9 * MIN..14 * MIN, 19 * MIN..33 * MIN, 36 * MIN..55 * MIN)
        Surface(Modifier.fillMaxSize()) {
            VoicesContent(
                playing,
                listOf(
                    VoiceLane("S1", "Anna Berg", anna, -17.6, -16.0, SpeakerSoundEntity(1, "Anna Berg")),
                    VoiceLane(
                        "S2",
                        "Ben Krug",
                        ben,
                        -27.9,
                        -14.5,
                        VoicePreset.REMOTE_MIC.on(SpeakerSoundEntity(1, "Ben Krug", trimDb = 1.5f)),
                    ),
                ),
                PlayerActions(),
                onSave = {},
                opened = "S2",
            )
        }
    }

    @Test
    fun calendar() = compose.render("readme-calendar", dark, art = drawnCovers) {
        val today = LocalDate.of(2026, 12, 12)
        val month = YearMonth.from(today)
        val counts = (1..today.dayOfMonth).filter { it % 4 != 1 }.associate { month.atDay(it) to it % 5 + 1 } +
            (month.atDay(6) to released.size)
        val shown = month.atDay(6)
        Surface {
            EpisodesScreen(EpisodeFilter.CALENDAR, null, 2, EpisodeActions(), onFilter = {}, calendar = {
                ReleaseCalendarScreen(
                    CalendarState(ReleaseMonth(month, counts), today, shown, month.minusYears(3)..month),
                    DayReleases(shown, released),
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
    fun clip() = compose.render("readme-clip", dark, art = drawnCovers, settleMs = WAVE_MS) {
        val source = ClipSource(3, playing.title.orEmpty(), playing.podcastTitle, null, null, "file:///3.mp3", 64 * MIN)
        val lines = transcript.lines.map { l ->
            ClipLine(l.startMs, l.endMs, l.text, transcript.speakerLabels[l.speakerId])
        }
        ClipEditorScreen(
            ClipData(source, lines, chapters = transcript.chapters, ads = listOf(ClipRange(0, 45_000))),
            ClipRange(55_000, 76_500),
            null,
            onDownload = {},
            onBack = {},
            artwork = { m -> AsyncImage(playing.artworkUri, null, m) },
            pcm = { _, _ -> SpeechLikePcm() },
        )
    }

    companion object {
        private const val MIN = 60_000L
        private const val WAVE_MS = 1_500L

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun modes() = listOf(arrayOf<Any>(false), arrayOf<Any>(true))

        internal val playing = PlayerUiState(
            connected = true,
            episodeId = 3,
            title = "Crossing the Col in Winter, with Ben Krug",
            podcastTitle = "Ridge Talk",
            artworkUri = "cover/4",
            isPlaying = true,
            showPause = true,
            positionMs = 22 * MIN + 14_000,
            durationMs = 64 * MIN,
            speed = 1.2f,
        )

        private fun chapter(ms: Long, title: String) = Chapter(ms, null, title, ChapterSource.AI)

        internal val content = PlayerContent(
            chapters = listOf(
                chapter(0, "Welcome to the hut"),
                chapter(4 * MIN, "Why go up in January?"),
                chapter(18 * MIN, "Reading the snow"),
                chapter(31 * MIN, "The night at the pass"),
                chapter(47 * MIN, "What to pack, what to leave"),
                chapter(58 * MIN, "Letters from listeners"),
            ),
            bookmarks = emptyList(),
            ownTranscript = true,
            adMarks = listOf(
                AdMark(0, 45_000, skip = true, inserted = true),
                AdMark(29 * MIN, 30 * MIN + 30_000, skip = true, inserted = false),
            ),
        )

        private val released = listOf(
            EpisodeSamples.row(1, "The Sound of an Empty Station", "Signal & Noise", 0.2, 52),
            EpisodeSamples.row(
                3,
                "Crossing the Col in Winter, with Ben Krug",
                "Ridge Talk",
                0.8,
                64,
                positionMin = 22,
                download = DownloadState.DONE,
            ),
            EpisodeSamples.row(5, "Why Sunsets Are Red", "Late Night Physics", 1.0, 29),
        )

        private val spoken = listOf(
            "A" to "Welcome to Ridge Talk. Today with a guest I have wanted to have here for a long time.",
            "B" to "Thank you. I walked up, so forgive me if I am still out of breath.",
            "A" to "You crossed the col in January. Alone. Why would anybody do that?",
            "B" to "Because it is quiet. In summer you queue at the summit, in winter you hear your own steps.",
            "A" to "And the snow? How do you know that a slope will hold?",
            "B" to "You never know. You look at the wind of the last three days, and you turn around early.",
            "A" to "Have you turned around often?",
            "B" to "More often than I arrived. That is the part nobody puts in their photo album.",
        )

        private val transcript = TranscriptData(
            lines = spoken.mapIndexed { i, (who, line) ->
                TranscriptLine(i, i * 11_000L, i * 11_000L + 10_500, who, line)
            },
            speakerLabels = mapOf("A" to "Anna Berg", "B" to "Ben Krug"),
            talkMs = mapOf("A" to 24 * MIN, "B" to 38 * MIN),
            chapters = listOf(chapter(0, "Welcome to the hut"), chapter(44_000, "Reading the snow")),
            analysed = true,
        )
    }
}
