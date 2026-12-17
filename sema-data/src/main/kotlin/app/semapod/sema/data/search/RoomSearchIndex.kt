/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.search

import androidx.room.Dao
import androidx.room.Query
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterPrecedence
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.search.SearchHit
import app.semapod.sema.core.search.SearchIndex
import app.semapod.sema.core.search.Snippet
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.Vector
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.SemVectorStore
import app.semapod.sema.data.sem.VectorHit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** v11 → v12: index the publisher transcripts already stored. */
class IndexPublisherSegments : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO publisher_segment_fts (episodeId, idx, text) " +
                "SELECT episodeId, idx, text FROM publisher_transcript_segment",
        )
    }
}

data class SearchHitRow(val episodeId: Long, val startMs: Long, val endMs: Long, val snippet: String)

data class SaidRow(val startMs: Long, val endMs: Long, val text: String, val own: Boolean)

@Dao
interface SearchDao {
    /** Analysed episodes: SEM utterances, newest episode first. */
    @Query(
        """
        SELECT u.episodeId, u.startMs, u.endMs,
               snippet(sem_utterance_fts, :open, :close, '…', -1, :tokens) AS snippet
        FROM sem_utterance_fts
        JOIN sem_utterance u ON u.rowId = sem_utterance_fts.rowid
        JOIN episode e ON e.id = u.episodeId
        WHERE sem_utterance_fts MATCH :match
        ORDER BY e.pubDateMs DESC, u.episodeId DESC, u.startMs
        LIMIT :limit
        """,
    )
    suspend fun utteranceHits(match: String, open: String, close: String, tokens: Int, limit: Int): List<SearchHitRow>

    /** Not yet analysed episodes: the publisher's transcript (an analysed episode is searched by its SEM only). */
    @Query(
        """
        SELECT s.episodeId, s.startMs, s.endMs,
               snippet(publisher_segment_fts, :open, :close, '…', -1, :tokens) AS snippet
        FROM publisher_segment_fts
        JOIN publisher_transcript_segment s
             ON s.episodeId = publisher_segment_fts.episodeId AND s.idx = publisher_segment_fts.idx
        JOIN episode e ON e.id = s.episodeId
        WHERE publisher_segment_fts MATCH :match
          AND NOT EXISTS (SELECT 1 FROM sem_utterance u WHERE u.episodeId = s.episodeId)
        ORDER BY e.pubDateMs DESC, s.episodeId DESC, s.startMs
        LIMIT :limit
        """,
    )
    suspend fun publisherHits(match: String, open: String, close: String, tokens: Int, limit: Int): List<SearchHitRow>

    /** [utteranceHits] of speakers with one of [labels] (S3-04). */
    @Query(
        """
        SELECT u.episodeId, u.startMs, u.endMs,
               snippet(sem_utterance_fts, :open, :close, '…', -1, :tokens) AS snippet
        FROM sem_utterance_fts
        JOIN sem_utterance u ON u.rowId = sem_utterance_fts.rowid
        JOIN sem_speaker s ON s.episodeId = u.episodeId AND s.speakerId = u.speakerId AND s.label IN (:labels)
        JOIN episode e ON e.id = u.episodeId
        WHERE sem_utterance_fts MATCH :match
        ORDER BY e.pubDateMs DESC, u.episodeId DESC, u.startMs
        LIMIT :limit
        """,
    )
    suspend fun utteranceHitsBy(
        match: String,
        labels: List<String>,
        open: String,
        close: String,
        tokens: Int,
        limit: Int,
    ): List<SearchHitRow>

    /** The speakers' names in analysed episodes, who talks most first. */
    @Query("SELECT label FROM sem_speaker WHERE label IS NOT NULL GROUP BY label ORDER BY SUM(talkTimeMs) DESC")
    fun observeSpeakerLabels(): Flow<List<String>>

    @Query("SELECT DISTINCT episodeId FROM sem_speaker WHERE label IN (:labels)")
    suspend fun episodesWith(labels: List<String>): List<Long>

    /** What is said in a stretch; `own`: by one of [labels]. */
    @Query(
        """
        SELECT u.startMs, u.endMs, u.text, EXISTS (
            SELECT 1 FROM sem_speaker s
            WHERE s.episodeId = u.episodeId AND s.speakerId = u.speakerId AND s.label IN (:labels)
        ) AS own
        FROM sem_utterance u
        WHERE u.episodeId = :episodeId AND u.endMs > :startMs AND u.startMs < :endMs ORDER BY u.idx
        """,
    )
    suspend fun saidBy(episodeId: Long, startMs: Long, endMs: Long, labels: List<String>): List<SaidRow>

    @Query(
        "SELECT text FROM sem_utterance " +
            "WHERE episodeId = :episodeId AND endMs > :startMs AND startMs < :endMs ORDER BY idx",
    )
    suspend fun utteranceText(episodeId: Long, startMs: Long, endMs: Long): List<String>
}

/** [SearchIndex] over the app database: both full-text indexes and the SEM chunk embeddings. */
class RoomSearchIndex(private val db: SemaPodDatabase) : SearchIndex {
    private val dao = db.searchDao()
    private val vectors = SemVectorStore(db.semDao())

    /** The people whose words can be searched, who talks most first; "Speaker 1" from a publisher is nobody. */
    val people: Flow<List<String>> = dao.observeSpeakerLabels().map { labels ->
        labels.filter { it.isNotBlank() && !it.last().isDigit() }.distinctBy(PersonNames::key)
    }

    override suspend fun lexical(match: String, limit: Int, person: String?): List<SearchHit> {
        if (person != null) {
            return dao.utteranceHitsBy(match, labels(person), Snippet.OPEN, Snippet.CLOSE, SNIPPET_TOKENS, limit).hits()
        }
        val sem = dao.utteranceHits(match, Snippet.OPEN, Snippet.CLOSE, SNIPPET_TOKENS, limit)
        val left = (limit - sem.size).coerceAtLeast(0)
        return (sem + dao.publisherHits(match, Snippet.OPEN, Snippet.CLOSE, SNIPPET_TOKENS, left)).hits()
    }

    override suspend fun semantic(
        query: FloatArray,
        modelId: String,
        limit: Int,
        minScore: Float,
        person: String?,
    ): List<SearchHit> {
        val labels = person?.let { labels(it) }
        val episodes = labels?.let { dao.episodesWith(it).toSet() }
        val k = minOf(limit, SEMANTIC_LIMIT)
        return vectors.nearest(
            Vector.of(query),
            modelId,
            EmbeddingKind.CHUNK,
            k,
            minScore = minScore,
            episodes = episodes,
        )
            .mapNotNull { h ->
                if (labels == null) {
                    val text = dao.utteranceText(h.episodeId, h.startMs, h.endMs).joinToString(" ")
                    SearchHit(h.episodeId, h.startMs, h.endMs, text.short())
                } else {
                    ownPart(h, dao.saidBy(h.episodeId, h.startMs, h.endMs, labels))
                }
            }
    }

    /** The person's words in a stretch that matches, or null when others say nearly all of it. */
    private fun ownPart(h: VectorHit, said: List<SaidRow>): SearchHit? {
        val own = said.filter { it.own }
        val text = own.joinToString(" ") { it.text }
        if (text.isEmpty() || text.length < said.sumOf { it.text.length } * MIN_OWN_PART) return null
        return SearchHit(h.episodeId, own.first().startMs, own.last().endMs, text.short())
    }

    /** Every spelling of [person] that analyses stored. */
    private suspend fun labels(person: String): List<String> {
        val key = PersonNames.key(person)
        return dao.observeSpeakerLabels().first().filter { PersonNames.key(it) == key }
    }

    private fun List<SearchHitRow>.hits() = map { SearchHit(it.episodeId, it.startMs, it.endMs, it.snippet) }

    private fun String.short() = if (length > SNIPPET_CHARS) take(SNIPPET_CHARS) + "…" else this

    override suspend fun chapters(episodeId: Long): List<Chapter> {
        val sem = db.semDao().chapters(episodeId).map { Chapter(it.startMs, it.endMs, it.title, it.source, it.summary) }
        val publisher = db.publisherDao().chapters(episodeId).map {
            Chapter(it.startMs, it.endMs, it.title, ChapterSource.PUBLISHER, toc = it.toc)
        }
        return ChapterPrecedence.effective(
            user = sem.filter { it.source == ChapterSource.USER },
            publisher = publisher,
            ai = sem.filter { it.source == ChapterSource.AI },
        )
    }

    private companion object {
        /** FTS snippet length in tokens, about a line on a phone. */
        const val SNIPPET_TOKENS = 16
        const val SNIPPET_CHARS = 160

        /** Each meaning hit costs a text lookup; more than this many chapters is noise anyway. */
        const val SEMANTIC_LIMIT = 100

        /** Less of a matching stretch than this and it is the others' topic, not the person's. */
        const val MIN_OWN_PART = 0.25f
    }
}
