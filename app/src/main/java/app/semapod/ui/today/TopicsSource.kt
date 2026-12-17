/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import android.content.Context
import android.util.Log
import app.semapod.sema.core.chapters.AdChapters
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.Vector
import app.semapod.sema.core.topics.ChapterRef
import app.semapod.sema.core.topics.ChapterVector
import app.semapod.sema.core.topics.KeptTopics
import app.semapod.sema.core.topics.Topic
import app.semapod.sema.core.topics.TopicMap
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.playback.EpisodeStateEntity
import app.semapod.sema.data.search.RoomSearchIndex
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The chapter last listened to and where its subject comes up again. */
data class Thread(val from: ChapterRef, val next: List<ChapterRef>)

/** An episode's chapters without its ad breaks, each with its end. */
internal suspend fun SemaPodDatabase.contentChapters(index: RoomSearchIndex, episodeId: Long): List<Chapter> {
    val ads = AdChapters(semDao().ads(episodeId).map { AdSegment(it.startMs, it.endMs, it.type, it.sponsor, 1f) })
    val all = index.chapters(episodeId).filter { it.toc }
    return all.mapIndexed { i, c -> c.copy(endMs = all.getOrNull(i + 1)?.startMs ?: c.endMs) }
        .filterNot { c -> c.endMs?.let { ads.covers(c.startMs, it) } ?: false }
}

/**
 * The topic map and the thread (S4-08). Reading all embeddings takes a moment in a big library, so the last map is
 * kept in the cache folder and shown at once; a new one is made only when the library's analysis has changed.
 */
@Singleton
class TopicsSource @Inject constructor(private val db: SemaPodDatabase, @ApplicationContext context: Context) {
    private val dao = db.dashboardDao()
    private val index = RoomSearchIndex(db)
    private val file = File(context.cacheDir, "topics.json")
    private val mutex = Mutex()
    private var loaded: Pair<String, TopicMap>? = null
    private var chapters: List<ChapterVector> = emptyList()

    @OptIn(FlowPreview::class)
    private val state = dao.observeMapState().distinctUntilChanged().debounce(SETTLE_MS)

    val topics: Flow<List<Topic>> = flow {
        var kept = readFile()
        kept?.let { emit(it.topics) }
        state.collect { now ->
            if (kept?.state != now) {
                val made = KeptTopics(now, map(now).topics())
                kept = made
                write(made)
                emit(made.topics)
            }
        }
    }.conflate().flowOn(Dispatchers.Default)

    /** Null while nothing was played, its episode isn't mapped or nothing else is on its subject. */
    val thread: Flow<Thread?> = combine(
        state,
        dao.observeLastPlayed().distinctUntilChanged { a, b -> a?.place() == b?.place() },
    ) { now, last ->
        last?.let { thread(map(now), it) }
    }.onStart { emit(null) }.distinctUntilChanged().conflate().flowOn(Dispatchers.Default)

    /** Good enough to tell chapters apart without looking again at every second played. */
    private fun EpisodeStateEntity.place() = Triple(episodeId, completed, positionMs / PLACE_MS)

    private suspend fun thread(map: TopicMap, last: EpisodeStateEntity): Thread? {
        val own = chapters.filter { it.ref.episodeId == last.episodeId }
        val from = if (last.completed) own.lastOrNull() else own.lastOrNull { it.ref.startMs <= last.positionMs }
        if (from == null) return null
        val near = map.near(setOf(from.ref), limit = MANY)
        val finished = dao.finished(near.map { it.episodeId }).toSet()
        return near.filter { it.episodeId !in finished }.take(NEXT).takeIf { it.isNotEmpty() }
            ?.let { Thread(from.ref, it) }
    }

    private suspend fun map(state: String): TopicMap = mutex.withLock {
        loaded?.takeIf { it.first == state }?.second ?: TopicMap(read(dao.embeddingModel()).also { chapters = it })
            .also { loaded = state to it }
    }

    private suspend fun read(modelId: String?): List<ChapterVector> {
        val all = mutableListOf<ChapterVector>()
        for (id in modelId?.let { dao.mapped(it, MAX_EPISODES) }.orEmpty()) {
            if (all.size < MAX_CHAPTERS) all += chapters(id, modelId)
        }
        return all
    }

    private suspend fun chapters(episodeId: Long, modelId: String?): List<ChapterVector> {
        val stretches = db.semDao().embeddings(episodeId)
            .filter { it.kind == EmbeddingKind.CHUNK && it.modelId == modelId }
        return db.contentChapters(index, episodeId).filter { it.title.isNotBlank() }.mapNotNull { c ->
            val end = c.endMs ?: Long.MAX_VALUE
            val own = stretches.filter { (it.startMs + it.endMs) / 2 in c.startMs until end }
            TopicMap.vector(own.map { Vector.fromBytes(it.vector) })?.let {
                val text = listOfNotNull(c.title, c.summary).joinToString(". ")
                ChapterVector(ChapterRef(episodeId, c.title, c.startMs), end, text, it)
            }
        }
    }

    private fun readFile(): KeptTopics? = try {
        file.takeIf { it.exists() }?.let { KeptTopics.parse(it.readText()) }
    } catch (e: IOException) {
        null.also { Log.i(TAG, "no topic cache (${e.javaClass.simpleName})") }
    }

    private fun write(kept: KeptTopics) {
        try {
            file.writeText(kept.toJson())
        } catch (e: IOException) {
            Log.i(TAG, "topic cache not written (${e.javaClass.simpleName})")
        }
    }

    private companion object {
        const val TAG = "Topics"

        /** An analysis writes in many steps; one map at its end is enough. */
        const val SETTLE_MS = 1_500L
        const val PLACE_MS = 60_000L
        const val MAX_EPISODES = 150
        const val MAX_CHAPTERS = 600
        const val MANY = 12
        const val NEXT = 3
    }
}
