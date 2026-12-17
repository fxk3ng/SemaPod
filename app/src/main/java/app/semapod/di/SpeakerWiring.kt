/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import android.content.Context
import app.semapod.ai.api.CapabilityRouter
import app.semapod.analysis.SpeakerSettings
import app.semapod.analysis.TuningSettings
import app.semapod.people.PeopleSettings
import app.semapod.player.library.LibraryHook
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.people.CastMaterial
import app.semapod.sema.core.people.CastReader
import app.semapod.sema.core.people.CastSource
import app.semapod.sema.core.people.CastStage
import app.semapod.sema.core.people.EpisodeCast
import app.semapod.sema.core.people.EpisodeInfo
import app.semapod.sema.core.people.PeopleJson
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.stages.DiarizeStage
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.speakers.NamesStage
import app.semapod.sema.core.speakers.ShowRef
import app.semapod.sema.core.speakers.SpeakerNamer
import app.semapod.sema.core.speakers.VoiceBook
import app.semapod.sema.core.speakers.VoiceLibrary
import app.semapod.sema.core.speakers.VoiceStore
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.llm.RoomLlmCache
import app.semapod.speakers.EncryptedVoiceLibrary
import app.semapod.speakers.EncryptedVoices
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.io.File
import javax.inject.Singleton

/**
 * Speakers (S3-03, S3-04): who hosts the episode and who is a guest (CAST, every analysis), who speaks when
 * (DIARIZE, when switched on in the AI settings; voices encrypted and not backed up, ADR-024), and who each speaker
 * is (NAMES, with the show's encrypted voice book).
 */
@Module
@InstallIn(SingletonComponent::class)
object SpeakerWiring {
    /** For the analysis and for the episode page (S5-53). */
    @Provides
    @Singleton
    fun castReader(
        router: CapabilityRouter,
        db: SemaPodDatabase,
        people: PeopleSettings,
        speakers: SpeakerSettings,
    ): CastReader = CastReader(
        LlmRunner(router, RoomLlmCache(db.llmCacheDao(), System::currentTimeMillis)),
        castSource(db),
    ) { people.enabled.value || speakers.enabled.value }

    @Provides
    @IntoSet
    fun castStage(reader: CastReader): PipelineStage = CastStage(reader)

    @Provides
    @IntoSet
    fun diarizeStage(
        router: CapabilityRouter,
        pcm: PcmStore,
        voices: VoiceStore,
        settings: SpeakerSettings,
        tuning: TuningSettings,
    ): PipelineStage = DiarizeStage(router, pcm, voices, tuning::tuning) { settings.enabled.value }

    /** One for the analysis and the transcript's corrections (S3-03d): it locks the voice books. */
    @Provides
    @Singleton
    fun speakerNamer(db: SemaPodDatabase, voices: VoiceStore, library: VoiceLibrary, settings: SpeakerSettings) =
        SpeakerNamer(
            voices,
            library,
            { episodeId ->
                db.episodeDao().get(episodeId)?.let {
                    ShowRef(it.podcastId, db.podcastDao().get(it.podcastId)?.title)
                }
            },
        ) { settings.enabled.value }

    @Provides
    @IntoSet
    fun namesStage(namer: SpeakerNamer): PipelineStage = NamesStage(namer)

    @Provides
    @Singleton
    fun encryptedVoiceLibrary(@ApplicationContext context: Context) =
        EncryptedVoiceLibrary(File(context.noBackupFilesDir, "voicebook"))

    @Provides
    fun voiceLibrary(library: EncryptedVoiceLibrary): VoiceLibrary = library

    /** Unsubscribing deletes what the show's voice book learned. */
    @Provides
    @IntoSet
    fun forgetShowVoices(library: VoiceLibrary): LibraryHook = object : LibraryHook {
        override suspend fun afterUnsubscribe(podcastId: Long) = library.save(podcastId, VoiceBook())
    }

    @Provides
    @Singleton
    fun voices(@ApplicationContext context: Context): VoiceStore =
        EncryptedVoices(File(context.noBackupFilesDir, "voices"))

    fun castSource(db: SemaPodDatabase) = object : CastSource {
        override suspend fun info(episodeId: Long): EpisodeInfo? {
            val episode = db.episodeDao().get(episodeId) ?: return null
            val podcast = db.podcastDao().get(episode.podcastId)
            return EpisodeInfo(
                podcastId = episode.podcastId,
                show = podcast?.title,
                title = episode.title,
                notes = episode.contentHtml?.let(::notesText)?.takeIf { it.isNotBlank() } ?: episode.summary,
                episodePersons = PeopleJson.decodePersons(episode.personsJson),
                podcastPersons = PeopleJson.decodePersons(podcast?.personsJson),
                author = podcast?.author,
            )
        }

        override suspend fun recent(podcastId: Long, except: Long, limit: Int) =
            db.semDao().showArtifacts(podcastId, EpisodeCast.KEY, except, limit).mapNotNull(EpisodeCast::decode)

        override suspend fun titles(podcastId: Long, except: Long, limit: Int) =
            db.titleDao().titles(podcastId, except, limit)
    }
}

/** Show notes as plain text with their line structure ([CastMaterial.signatures] reads lines). */
internal fun notesText(html: String): String = html
    .replace(LINE_BREAK, "\n")
    .replace(TAG, "")
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
    .replace("&lt;", "<").replace("&gt;", ">")
    .lines().joinToString("\n") { it.trim() }
    .replace(BLANK_LINES, "\n")
    .trim()

private val LINE_BREAK = Regex("""(?i)<br\s*/?>|</(?:p|li|div|h[1-6])>""")
private val TAG = Regex("<[^>]+>")
private val BLANK_LINES = Regex("""\n{2,}""")
