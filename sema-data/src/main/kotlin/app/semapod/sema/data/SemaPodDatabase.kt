/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import app.semapod.sema.data.download.DownloadDao
import app.semapod.sema.data.download.DownloadEntity
import app.semapod.sema.data.library.AutoAnalysisDao
import app.semapod.sema.data.library.EpisodeDao
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.EpisodeListDao
import app.semapod.sema.data.library.EpisodeTranscriptEntity
import app.semapod.sema.data.library.JournalDao
import app.semapod.sema.data.library.NewEpisodeDao
import app.semapod.sema.data.library.PodcastDao
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.library.PodcastPlaybackDao
import app.semapod.sema.data.library.RefetchFeeds
import app.semapod.sema.data.library.ReleaseDao
import app.semapod.sema.data.library.TitleDao
import app.semapod.sema.data.llm.LlmCacheDao
import app.semapod.sema.data.llm.LlmCacheEntity
import app.semapod.sema.data.people.EpisodePersonEntity
import app.semapod.sema.data.people.PeopleDao
import app.semapod.sema.data.people.PersonPodcastsEntity
import app.semapod.sema.data.people.PersonProfileEntity
import app.semapod.sema.data.people.WikiPersonEntity
import app.semapod.sema.data.playback.BookmarkEntity
import app.semapod.sema.data.playback.ClipDao
import app.semapod.sema.data.playback.ClipEntity
import app.semapod.sema.data.playback.DashboardDao
import app.semapod.sema.data.playback.EpisodeMarksDao
import app.semapod.sema.data.playback.EpisodeStateEntity
import app.semapod.sema.data.playback.FavoriteEntity
import app.semapod.sema.data.playback.ListeningDao
import app.semapod.sema.data.playback.ListeningEntity
import app.semapod.sema.data.playback.PlaybackDao
import app.semapod.sema.data.playback.PlaylistDao
import app.semapod.sema.data.playback.PlaylistEntity
import app.semapod.sema.data.playback.PlaylistItemEntity
import app.semapod.sema.data.playback.QueueItemEntity
import app.semapod.sema.data.playback.SpeakerSoundDao
import app.semapod.sema.data.playback.SpeakerSoundEntity
import app.semapod.sema.data.publisher.PublisherChapterEntity
import app.semapod.sema.data.publisher.PublisherDao
import app.semapod.sema.data.publisher.PublisherImportEntity
import app.semapod.sema.data.publisher.PublisherSegmentEntity
import app.semapod.sema.data.publisher.PublisherSegmentFts
import app.semapod.sema.data.search.IndexPublisherSegments
import app.semapod.sema.data.search.SearchDao
import app.semapod.sema.data.sem.AdMemoryDao
import app.semapod.sema.data.sem.AnalysisOverviewDao
import app.semapod.sema.data.sem.SemAdEntity
import app.semapod.sema.data.sem.SemArtifactEntity
import app.semapod.sema.data.sem.SemChapterEntity
import app.semapod.sema.data.sem.SemChunkEntity
import app.semapod.sema.data.sem.SemDao
import app.semapod.sema.data.sem.SemEmbeddingEntity
import app.semapod.sema.data.sem.SemEntityEntity
import app.semapod.sema.data.sem.SemMentionEntity
import app.semapod.sema.data.sem.SemSpeakerEntity
import app.semapod.sema.data.sem.SemStageEntity
import app.semapod.sema.data.sem.SemSummaryEntity
import app.semapod.sema.data.sem.SemUtteranceEntity
import app.semapod.sema.data.sem.SemUtteranceFts
import app.semapod.sema.data.sem.SemWordEntity

/**
 * The one app database (ADR-006): library now, SEM tables, FTS5 and the vector index from S2-01. One file keeps
 * S1-09's local backup a single consistent copy. Schemas are exported to `sema-data/schemas/`; every version bump
 * needs a migration plus a migration test, never destructive fallback (users' listening history lives here).
 */
@Database(
    entities = [
        PodcastEntity::class,
        EpisodeEntity::class,
        EpisodeTranscriptEntity::class,
        EpisodeStateEntity::class,
        BookmarkEntity::class,
        QueueItemEntity::class,
        DownloadEntity::class,
        PublisherChapterEntity::class,
        PublisherSegmentEntity::class,
        PublisherImportEntity::class,
        SemStageEntity::class,
        SemWordEntity::class,
        SemUtteranceEntity::class,
        SemUtteranceFts::class,
        SemSpeakerEntity::class,
        SemChapterEntity::class,
        SemAdEntity::class,
        SemEntityEntity::class,
        SemMentionEntity::class,
        SemSummaryEntity::class,
        SemEmbeddingEntity::class,
        SemChunkEntity::class,
        SemArtifactEntity::class,
        LlmCacheEntity::class,
        PublisherSegmentFts::class,
        FavoriteEntity::class,
        WikiPersonEntity::class,
        EpisodePersonEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class,
        PersonProfileEntity::class,
        PersonPodcastsEntity::class,
        SpeakerSoundEntity::class,
        ClipEntity::class,
        ListeningEntity::class,
    ],
    version = 27,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), // S1-06: episode_state, bookmark, queue_item (new tables only)
        AutoMigration(from = 2, to = 3), // S1-05: download table, podcast.autoDownload (default 0)
        AutoMigration(from = 3, to = 4), // S1-07: publisher chapters, transcript segments, import state
        AutoMigration(from = 4, to = 5), // S1-07: episode.inlineChaptersJson (Podlove Simple Chapters)
        AutoMigration(from = 5, to = 6), // S2-01: SEM tables, utterance full-text index (FTS4), embeddings
        AutoMigration(from = 6, to = 7), // S2-02: sem_chunk (pipeline checkpoints)
        AutoMigration(from = 7, to = 8), // S2-04: sem_artifact (VAD regions, language windows)
        AutoMigration(from = 8, to = 9), // S2-05: sem_word.sourceSpeaker (publisher speaker names)
        AutoMigration(from = 9, to = 10), // S2-06: llm_cache (content-addressed LLM results)
        AutoMigration(from = 10, to = 11), // S2-08: sem_summary.quotes, .chapterNotes (JSON)
        AutoMigration(from = 11, to = 12, spec = IndexPublisherSegments::class), // S2-10: publisher_segment_fts
        AutoMigration(from = 12, to = 13), // S1-13: episode_favorite, podcast.notifyNew (default 0)
        AutoMigration(from = 13, to = 14), // S3-02c: podcast.playHostReads (default 0)
        AutoMigration(from = 14, to = 15), // S4-06a: people (wiki_person, episode_person), feed personsJson
        AutoMigration(from = 15, to = 16), // S3-06a: podcast.enhanceSpeech (default 0)
        AutoMigration(from = 16, to = 17, spec = RefetchFeeds::class), // S1-22: podcast.categories
        AutoMigration(from = 17, to = 18), // S2-13: podcast.autoAnalyse (default 1)
        AutoMigration(from = 18, to = 19), // S5-08: podcast.speed (null), .skipFirstS, .skipLastS (default 0)
        AutoMigration(from = 19, to = 20), // S5-16: playlist, playlist_item (new tables only)
        AutoMigration(from = 20, to = 21), // S5-19/20: person_profile, person_podcasts (caches, new tables only)
        AutoMigration(from = 21, to = 22), // S3-06: speaker_sound (new table only)
        AutoMigration(from = 22, to = 23), // S4-05: clip (new table only)
        AutoMigration(from = 23, to = 24), // S4-08: listening (new table only)
        AutoMigration(from = 24, to = 25), // S5-55: podcast.analyseOnly, download.analysisOnly (default 0)
        AutoMigration(from = 25, to = 26, spec = RefetchFeeds::class), // S5-56: podcast.supportJson
        AutoMigration(from = 26, to = 27, spec = RefetchFeeds::class), // S5-57: podroll, licence, soundbites, comments
    ],
)
// One accessor per DAO; splitting the database class to satisfy a function count would only add indirection.
@Suppress("TooManyFunctions")
abstract class SemaPodDatabase : RoomDatabase() {
    abstract fun podcastDao(): PodcastDao

    abstract fun journalDao(): JournalDao

    abstract fun autoAnalysisDao(): AutoAnalysisDao

    abstract fun episodeDao(): EpisodeDao

    abstract fun episodeListDao(): EpisodeListDao

    abstract fun releaseDao(): ReleaseDao

    abstract fun episodeMarksDao(): EpisodeMarksDao

    abstract fun newEpisodeDao(): NewEpisodeDao

    abstract fun podcastPlaybackDao(): PodcastPlaybackDao

    abstract fun analysisOverviewDao(): AnalysisOverviewDao

    abstract fun adMemoryDao(): AdMemoryDao

    abstract fun titleDao(): TitleDao

    abstract fun playbackDao(): PlaybackDao

    abstract fun speakerSoundDao(): SpeakerSoundDao

    abstract fun clipDao(): ClipDao

    abstract fun listeningDao(): ListeningDao

    abstract fun dashboardDao(): DashboardDao

    abstract fun downloadDao(): DownloadDao

    abstract fun publisherDao(): PublisherDao

    abstract fun semDao(): SemDao

    abstract fun llmCacheDao(): LlmCacheDao

    abstract fun searchDao(): SearchDao

    abstract fun peopleDao(): PeopleDao

    abstract fun playlistDao(): PlaylistDao

    companion object {
        const val FILE_NAME = "semapod.db"

        fun open(context: Context): SemaPodDatabase =
            Room.databaseBuilder(context.applicationContext, SemaPodDatabase::class.java, FILE_NAME).build()
    }
}
