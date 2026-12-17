/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.screens

import app.semapod.sema.data.library.PodcastWithCount

/** Made-up shows and episodes in the shape of a real library (German and English, long and short titles). */
internal object Samples {
    private const val DAY = 86_400_000L
    private const val NOW = 1_796_600_000_000L

    val podcasts = listOf(
        PodcastWithCount(
            1, "https://e.org/1", "Ridge Talk", "Anna Beispiel", "https://img/1", NOW, null, false, 214,
            NOW - DAY / 3,
        ),
        PodcastWithCount(
            2, "https://e.org/2", "Das Wetter von morgen – der Klimapodcast", "Hörfunk Nord", "https://img/2",
            NOW, null, false, 87,
            NOW - DAY,
        ),
        PodcastWithCount(
            3, "https://e.org/3", "Signal & Noise", "Ben Example", "https://img/3", NOW, null, false, 412,
            NOW - 2 * DAY,
        ),
        PodcastWithCount(
            4, "https://e.org/4", "Medienmagazin", "Studio Süd", "https://img/4", NOW, null, false, 1203,
            NOW - 4 * DAY,
        ),
        PodcastWithCount(5, "https://e.org/5", "Old Show", null, null, NOW, "HTTP 503", false, 7, NOW - 400 * DAY),
        PodcastWithCount(
            6, "https://e.org/6", "Hut to Hut", "Clara Muster", "https://img/6", NOW, null, false, 33,
            NOW - 9 * DAY,
        ),
        PodcastWithCount(
            7, "https://e.org/7", "Late Night Physics", "Dana Probe", "https://img/7", NOW, null, false, 150,
            NOW - 12 * DAY,
        ),
    )
}

/** The library with feed categories, for the category chips (S1-22). */
internal val podcastsWithCategories = Samples.podcasts.mapIndexed { i, p ->
    p.copy(categories = listOf("News\nPolitics", "Science", "Society & Culture", "TV & Film", "News")[i % 5])
}

/** A week of new episodes, dated from the real clock so the Journal's day headings read Today, Yesterday, … */
internal object JournalSamples {
    private const val HOUR = 3_600_000L

    private fun row(
        id: Long,
        hoursAgo: Long,
        title: String,
        show: String,
        cat: String,
        notes: String,
        ai: String? = null,
    ) = app.semapod.sema.data.library.JournalRow(
        episodeId = id, podcastId = id % 4, title = title, pubDateMs = System.currentTimeMillis() - hoursAgo * HOUR,
        durationS = 3_000 + id * 400, imageUrl = "https://img/$id", summary = notes, contentHtml = null,
        podcastTitle = show, podcastImageUrl = null, categories = cat, aiSummary = ai, aiTldr = null,
        completed = id == 6L, positionMs = null,
    )

    val rows = listOf(
        row(
            1,
            2,
            "Schlaflos durch die Nacht (Spezial mit Jonas Winterfeld)",
            "Kaffee & Krümel",
            "Comedy\nNews",
            "Die ausführliche Nachtschicht mit Jonas Winterfeld: Was lange Samstagabende über das " +
                "Fernsehen von früher erzählen, und warum das Publikum trotzdem einschaltet. Präsentiert von " +
                "Datafix.",
        ),
        row(
            2,
            5,
            "Warum bauen Sie die Brücke nicht, Carla Winter? (161)",
            "basisnah.",
            "News\nPolitics",
            "Carla Winter leitet das Bauamt einer mittelgroßen Stadt. Ein Gespräch über Genehmigungen, " +
                "kaputte Brücken und die Frage, wer am Ende unterschreibt.",
        ),
        row(
            3,
            7,
            "#506 – Walking Robots and the Future of Mountain Rescue",
            "Max Feldmann Podcast",
            "Technology",
            "David Marlowe is a robotics researcher and lead author of Horizon 2030, detailed scenarios of " +
                "how machines could help where helicopters can't fly.",
            ai = "Marlowe walks through the Horizon 2030 scenario, where it went wrong so far, and what a " +
                "slower start would change for rescue teams.",
        ),
        row(
            4,
            26,
            "Hafenstadt: Wenn der Fahrplan nicht mehr überzeugt",
            "Wirtschaft am Morgen",
            "News",
            "Auf den letzten Metern könnte die lange als sicher geglaubte neue Fährlinie noch scheitern. " +
                "Das wäre ein Segen für die Busse, aber nicht die Lösung des Problems.",
        ),
        row(
            5,
            30,
            "183: N3ON",
            "Signal Stories",
            "Technology\nTrue Crime",
            "N3ON tests the locks of other people's buildings, and companies pay her to do it. Sometimes a " +
                "door she opens leads somewhere she never wanted to go.",
        ),
        row(
            6,
            50,
            "Magazin Royal, Wanderdünen, Pohlmann und sein Publikum, Marani und El-Amin",
            "Die Neuen Zeitreisen",
            "News\nPolitics",
            "Wolfram nimmt sich die Sendung „Magazin Royal“ vor. Stefan zeigt, wie Nachrichten vor hundert " +
                "Jahren klangen.",
        ),
        row(
            7,
            75,
            "Die Nacht, die alles verändern kann. Mit Annika Lehnert",
            "NACHTSCHICHT.",
            "News",
            "Nur wenige Stunden fehlen bis zum ersten Zug über die neue Strecke.",
        ),
    )

    val page = app.semapod.ui.library.Journal.page(
        rows,
        app.semapod.ui.library.JournalPeriod.WEEK,
        java.time.ZoneId.systemDefault(),
    )
}

internal object EpisodeSamples {
    private const val DAY = 86_400_000L
    private const val NOW = 1_796_600_000_000L
    private const val MIN = 60_000L

    fun row(
        id: Long,
        title: String,
        podcast: String,
        ageDays: Double,
        minutes: Long,
        positionMin: Long? = null,
        played: Boolean = false,
        download: app.semapod.sema.data.download.DownloadState? = null,
        favorite: Boolean = false,
        notes: String? = null,
    ) = app.semapod.sema.data.library.EpisodeListRow(
        episode = app.semapod.sema.data.library.EpisodeEntity(
            id = id, podcastId = id % 7 + 1, stableId = "e$id", guid = "e$id", title = title, summary = notes,
            contentHtml = notes, link = null, pubDateMs = NOW - (ageDays * DAY).toLong(),
            enclosureUrl = "https://e.org/$id.mp3", enclosureType = "audio/mpeg", enclosureBytes = null,
            durationS = minutes * 60, season = null, episodeNumber = null, episodeType = null, explicit = null,
            imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = NOW,
        ),
        podcastTitle = podcast,
        podcastImageUrl = "https://img/${id % 7 + 1}",
        positionMs = positionMin?.let { it * MIN },
        stateDurationMs = null,
        completed = played,
        lastPlayedMs = null,
        downloadState = download,
        bytesDone = download?.let { 21_000_000L },
        bytesTotal = download?.let { 48_000_000L },
        favorite = favorite,
    )

    val list = listOf(
        row(1, "#360 – Das war nur eins ihrer Spielchen (John Larkin)", "Signal & Noise", 0.2, 112),
        row(
            2,
            "Wie der Regenmacher die Stadt verändert",
            "Das Wetter von morgen – der Klimapodcast",
            0.8,
            38,
            positionMin = 14,
            download = app.semapod.sema.data.download.DownloadState.DONE,
        ),
        row(
            3,
            "Ep. 214: Crossing the Col in Winter",
            "Ridge Talk",
            1.5,
            64,
            download = app.semapod.sema.data.download.DownloadState.RUNNING,
        ),
        row(
            4,
            "Schlaflos durch die Nacht (Spezial mit Jonas Winterfeld)",
            "Medienmagazin",
            3.0,
            71,
            favorite = true,
        ),
        row(5, "Hut to Hut, Part 3: The Long Descent", "Hut to Hut", 6.0, 45, played = true),
        row(6, "Why the Sky Is Blue (and Sunsets Are Red)", "Late Night Physics", 9.0, 29),
        row(7, "Ep. 213: Gear for Cold Nights", "Ridge Talk", 12.0, 58, played = true),
    )

    const val NOTES = "<p>Diesmal zu Gast ist der Journalist Jonas Winterfeld. Wir sprechen über drei Jahrzehnte " +
        "Samstagabendshow, über Wettkönige und über die Frage, wer nachts noch fernsieht.</p>" +
        "<p>00:00 Begrüßung<br>04:12 Die erste Sendung<br>31:40 Die Wette mit den Baggern<br>58:03 Abschied</p>" +
        "<p>Unterstützt uns auf <a href=\"https://example.org\">example.org</a>.</p>"
}

internal object PlayerSamples {
    private const val MIN = 60_000L

    val state = app.semapod.player.playback.PlayerUiState(
        connected = true,
        episodeId = 4,
        title = "Schlaflos durch die Nacht (Spezial mit Jonas Winterfeld)",
        podcastTitle = "Medienmagazin",
        artworkUri = "https://img/4",
        isPlaying = true,
        showPause = true,
        positionMs = 22 * MIN + 14_000,
        durationMs = 71 * MIN,
        speed = 1.2f,
        skipSilence = true,
    )

    private fun ch(min: Long, title: String) = app.semapod.sema.core.publisher.Chapter(
        min * MIN,
        null,
        title,
        app.semapod.sema.core.publisher.ChapterSource.AI,
    )

    val content = app.semapod.ui.player.PlayerContent(
        chapters = listOf(
            ch(0, "Begrüßung"),
            ch(4, "Die erste Sendung"),
            ch(18, "Wettkönige und ihre Bagger"),
            ch(31, "Die Wette, die schiefging"),
            ch(47, "Gäste, die nie wiederkamen"),
            ch(58, "Abschied"),
        ),
        bookmarks = listOf(
            app.semapod.sema.data.playback.BookmarkEntity(id = 1, episodeId = 4, positionMs = 754_000, createdMs = 0),
        ),
        ownTranscript = true,
        adMarks = listOf(
            app.semapod.ads.AdMark(0, 45_000, skip = true, inserted = true),
            app.semapod.ads.AdMark(29 * MIN, 30 * MIN + 30_000, skip = true, inserted = false),
            app.semapod.ads.AdMark(52 * MIN, 53 * MIN, skip = false, inserted = false),
        ),
    )
}

internal object TranscriptSamples {
    private val text = listOf(
        "A" to "Herzlich willkommen zu einer neuen Folge. Heute mit einem Gast, auf den ich mich sehr gefreut habe.",
        "B" to
            "Danke für die Einladung. Ich habe mir zur Vorbereitung tatsächlich alle Sendungen noch einmal angesehen.",
        "A" to "Alle? Das sind über zweihundert Stunden.",
        "B" to "Na ja, sagen wir: die wichtigen Stellen. Und die Wetten. Vor allem die Wetten.",
        "A" to "Fangen wir am Anfang an. Wie war die erste Sendung?",
        "B" to "Chaotisch. Das Studio war zu klein, die Kameras standen falsch, und trotzdem hat man sofort gemerkt, " +
            "dass da etwas Neues passiert.",
        "A" to "Und das Publikum?",
        "B" to "Das Publikum hat es geliebt. Es gab keine Vorlage für so etwas im deutschen Fernsehen.",
        "A" to "Kommen wir zu den Baggern.",
        "B" to "Ah, die Bagger. Das ist natürlich die berühmteste Wette von allen.",
    )
    val data = app.semapod.feature.transcript.TranscriptData(
        lines = text.mapIndexed { i, (speaker, line) ->
            app.semapod.feature.transcript.TranscriptLine(i, i * 22_000L, i * 22_000L + 20_000, speaker, line)
        },
        speakerLabels = mapOf("A" to "Anna Beispiel", "B" to "Jonas Winterfeld"),
        talkMs = mapOf("A" to 1_500_000L, "B" to 2_700_000L),
        chapters = listOf(
            app.semapod.sema.core.publisher.Chapter(
                0,
                88_000,
                "Begrüßung",
                app.semapod.sema.core.publisher.ChapterSource.AI,
            ),
            app.semapod.sema.core.publisher.Chapter(
                88_000,
                null,
                "Die erste Sendung",
                app.semapod.sema.core.publisher.ChapterSource.AI,
            ),
        ),
        analysed = true,
    )
}
