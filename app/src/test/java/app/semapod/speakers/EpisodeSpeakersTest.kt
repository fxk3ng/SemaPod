/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.speakers

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.feature.transcript.NameSource
import app.semapod.feature.transcript.SpeakerEdit
import app.semapod.feature.transcript.TranscriptLine
import app.semapod.sema.core.people.EpisodeCast
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.speakers.ShowRef
import app.semapod.sema.core.speakers.SpeakerNamer
import app.semapod.sema.core.speakers.VoiceBook
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.sem.SemStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.crypto.KeyGenerator

/** S3-03d: a correction changes the transcript's names, is kept, teaches the voice; deleting a person wipes it. */
@RunWith(RobolectricTestRunner::class)
class EpisodeSpeakersTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, SemaPodDatabase::class.java).allowMainThreadQueries().build()
    private val store = SemStore(db.semDao())
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val voices by lazy { EncryptedVoices(tmp.newFolder("voices")) { key } }
    private val library by lazy { EncryptedVoiceLibrary(tmp.newFolder("voicebook")) { key } }
    private val speakers by lazy {
        val show: suspend (Long) -> ShowRef? = { id -> db.episodeDao().get(id)?.let { ShowRef(it.podcastId, "Lage") } }
        EpisodeSpeakers(db, library, SpeakerNamer(voices, library, show))
    }
    private val turns = List(6) { i -> Utterance("S${i % 2 + 1}", i * 20_000L, (i + 1) * 20_000L, "Satz $i", 0, 0) }
    private val lines = turns.mapIndexed { i, u -> TranscriptLine(i, u.startMs, u.endMs, u.speakerId, u.text) }

    @After
    fun close() = db.close()

    @Test
    fun namingASpeakerIsShownKeptAndTeachesTheVoice() = runTest {
        val (show, episode) = episode()
        library.save(show, VoiceBook().learn("Max Weber", 99, FloatArray(4) { if (it == 3) 1f else 0f }))
        assertEquals(listOf("Anna Berg", "Max Weber"), speakers.observe(episode).first()(lines).people)

        speakers.edit(episode, "S1", SpeakerEdit.Name("Anna Berg"))
        assertEquals("Anna Berg", label(episode, "S1"))
        val shown = speakers.observe(episode).first()(lines)
        assertEquals(NameSource.LISTENER, shown.tags.getValue("S1").source)
        assertEquals(setOf("S1"), shown.decided)
        assertTrue(library.load(show).people.any { it.name == "Anna Berg" })

        store.clearAnalysis(episode)
        analysed(episode)
        assertEquals(setOf("S1"), speakers.observe(episode).first()(lines).decided)

        speakers.edit(episode, "S1", SpeakerEdit.Undo)
        assertNull(label(episode, "S1"))
        assertTrue(library.load(show).people.none { it.name == "Anna Berg" })
    }

    @Test
    fun deletingAPersonWipesTheirVoiceFromBooksAndEpisodes() = runTest {
        val (_, episode) = episode()
        speakers.edit(episode, "S1", SpeakerEdit.Name("Anna Berg"))
        val learned = LearnedVoices(db, voices, library)
        assertEquals(listOf("Anna Berg" to 1), learned.people())

        learned.forget("anna berg")
        assertTrue(learned.people().isEmpty())
        assertEquals(setOf("S2"), voices.load(episode).keys)
        assertEquals("the name stays in the transcript", "Anna Berg", label(episode, "S1"))

        learned.forgetAll()
        assertTrue(voices.load(episode).isEmpty())
    }

    private suspend fun label(episode: Long, id: String) = store.load(episode).speakers.first { it.id == id }.label

    private suspend fun analysed(episode: Long) {
        val record = StageRecord("merge", "x", 1, "h", 1)
        store.saveMerged(
            episode,
            emptyList(),
            turns,
            listOf("S1", "S2").map {
                SemSpeaker(it, null, talkTimeMs = 60_000)
            },
            record,
        )
        val cast = EpisodeCast(listOf("Anna Berg"), emptyList())
        store.saveArtifact(episode, EpisodeCast.KEY, cast.encode(), record.copy(stage = "cast"))
    }

    private suspend fun episode(): Pair<Long, Long> {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/a.xml", title = "Lage", subscribedAtMs = 1),
        )
        val e = EpisodeEntity(
            podcastId = 0, stableId = "a", guid = "a", title = "a", summary = null, contentHtml = null, link = null,
            pubDateMs = 0, enclosureUrl = "https://cdn.example.org/a.mp3", enclosureType = "audio/mpeg",
            enclosureBytes = null, durationS = null, season = null, episodeNumber = null, episodeType = null,
            explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
        )
        db.episodeDao().sync(pid, listOf(IncomingEpisode(e, emptyList())), nowMs = 1)
        val id = db.episodeDao().forPodcast(pid).single().id
        analysed(id)
        voices.save(id, mapOf("S1" to floatArrayOf(1f, 0f, 0f, 0f), "S2" to floatArrayOf(0f, 1f, 0f, 0f)))
        return pid to id
    }
}
