/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.topics

import app.semapod.sema.core.sem.Vector
import app.semapod.sema.core.summary.KeywordTitle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Where a chapter is. */
data class ChapterRef(val episodeId: Long, val title: String, val startMs: Long)

/** A chapter with what it is about: its [vector] is the mean of its stretches' embeddings, [text] names it. */
data class ChapterVector(val ref: ChapterRef, val endMs: Long, val text: String, val vector: Vector)

/** Chapters of several episodes that belong together, the most typical first. */
data class Topic(val label: String, val chapters: List<ChapterRef>) {
    val episodes: Int get() = chapters.distinctBy { it.episodeId }.size
}

/** Topics as they are kept between starts; [state] says of which library. */
data class KeptTopics(val state: String, val topics: List<Topic>) {
    fun toJson(): String = buildJsonObject {
        put("state", state)
        putJsonArray("topics") {
            topics.forEach { t ->
                addJsonObject {
                    put("label", t.label)
                    putJsonArray("chapters") {
                        t.chapters.forEach { c ->
                            addJsonObject {
                                put("episode", c.episodeId)
                                put("title", c.title)
                                put("start", c.startMs)
                            }
                        }
                    }
                }
            }
        }
    }.toString()

    companion object {
        /** Null for another version's or a cut-off text. */
        fun parse(text: String): KeptTopics? = try {
            val root = Json.parseToJsonElement(text).jsonObject
            KeptTopics(
                root.getValue("state").jsonPrimitive.content,
                root.getValue("topics").jsonArray.map { it.jsonObject }.map { t ->
                    Topic(
                        t.getValue("label").jsonPrimitive.content,
                        t.getValue("chapters").jsonArray.map { it.jsonObject }.map { c ->
                            ChapterRef(
                                c.getValue("episode").jsonPrimitive.long,
                                c.getValue("title").jsonPrimitive.content,
                                c.getValue("start").jsonPrimitive.long,
                            )
                        },
                    )
                },
            )
        } catch (_: IllegalArgumentException) { // SerializationException is one
            null
        } catch (_: NoSuchElementException) {
            null
        }
    }
}

/**
 * What the library talks about (S4-08): chapters grouped by their embeddings, and for one chapter its nearest.
 *
 * It is as good as the embedder. With the lexical one (S2-12) two chapters are near when they share unusual words;
 * the same topic in other words, or in another language, is not found. So that everyday words don't hold the
 * groups together, each dimension counts the more the fewer chapters use it; for a neural embedder, whose
 * dimensions are all in use, this changes nothing, and taking off the common mean does the same job.
 */
class TopicMap(private val chapters: List<ChapterVector>) {
    private val points: List<Vector> = spread(chapters.map { it.vector })

    /**
     * Spherical k-means with more groups than needed; those of fewer than [MIN_CHAPTERS] chapters or a single
     * episode are not topics of the library and go. Deterministic: the same library gives the same map.
     */
    fun topics(max: Int = MAX_TOPICS): List<Topic> {
        if (chapters.size < MIN_LIBRARY) return emptyList()
        val group = group(sqrt(chapters.size.toDouble()).roundToInt().coerceAtLeast(2))
        val kept = chapters.indices.groupBy { group[it] }.values
            .filter { of -> of.size >= MIN_CHAPTERS && of.distinctBy { chapters[it].ref.episodeId }.size >= 2 }
            .map { of ->
                val centre = mean(of.map { points[it] })
                of.sortedByDescending { points[it] cosine centre }
            }
            .sortedByDescending { it.size }
            .take(max)
        val labels = KeywordTitle.titles(kept.map { of -> of.joinToString("\n") { chapters[it].text } })
        return kept.mapIndexed { i, of ->
            Topic(labels[i].ifEmpty { chapters[of.first()].ref.title }, of.map { chapters[it].ref })
        }
    }

    /**
     * The chapters closest to [of] (chapters of one episode) in other episodes. Only ones that stand out from the
     * rest of the library are "on the same thread"; what that takes depends on the embedder, so it is measured
     * against all the others rather than fixed.
     */
    fun near(of: Set<ChapterRef>, limit: Int = MAX_NEAR): List<ChapterRef> {
        val own = chapters.indices.filter { chapters[it].ref in of }
        val others = chapters.indices.filter { i -> of.none { it.episodeId == chapters[i].ref.episodeId } }
        if (own.isEmpty() || others.size < MIN_LIBRARY) return emptyList()
        val centre = mean(own.map { points[it] })
        val scored = others.map { it to (points[it] cosine centre).toDouble() }
        val average = scored.sumOf { it.second } / scored.size
        val deviation = sqrt(scored.sumOf { (it.second - average) * (it.second - average) } / scored.size)
        return scored.filter { it.second > 0 && it.second >= average + OUTSTANDING * deviation }
            .sortedByDescending { it.second }
            .distinctBy { chapters[it.first].ref.episodeId }
            .take(limit)
            .map { chapters[it.first].ref }
    }

    private fun group(k: Int): IntArray {
        // Each new centre is the chapter least like the ones before; the first is the most ordinary one.
        val first = points.indices.maxBy { i -> points.sumOf { (points[i] cosine it).toDouble() } }
        val centres = mutableListOf(points[first])
        val closest = FloatArray(points.size) { points[it] cosine centres[0] }
        while (centres.size < minOf(k, points.size)) {
            val next = points[closest.indices.minBy { closest[it] }]
            centres += next
            closest.indices.forEach { closest[it] = maxOf(closest[it], points[it] cosine next) }
        }
        var group = IntArray(points.size)
        repeat(ROUNDS) {
            val now = IntArray(points.size) { i -> centres.indices.maxBy { points[i] cosine centres[it] } }
            if (it > 0 && now.contentEquals(group)) return group
            group = now
            centres.indices.forEach { c ->
                val of = points.indices.filter { now[it] == c }
                if (of.isNotEmpty()) centres[c] = mean(of.map { points[it] })
            }
        }
        return group
    }

    companion object {
        /** Fewer chapters than this are read faster than mapped. */
        const val MIN_LIBRARY = 8
        const val MAX_TOPICS = 10
        private const val MIN_CHAPTERS = 3
        private const val MAX_NEAR = 3
        private const val OUTSTANDING = 2.0
        private const val ROUNDS = 15

        private fun mean(of: List<Vector>): Vector {
            val sum = FloatArray(of.first().dim)
            of.forEach { v -> for (d in sum.indices) sum[d] += v[d] }
            return Vector.of(sum)
        }

        /** [vectors] weighted by how few of them use a dimension, without their common mean, unit length again. */
        internal fun spread(vectors: List<Vector>): List<Vector> {
            val dim = vectors.firstOrNull()?.dim ?: return emptyList()
            val used = IntArray(dim)
            vectors.forEach { v -> for (d in 0 until dim) if (v[d] != 0f) used[d]++ }
            val weight = FloatArray(dim) { ln(1f + vectors.size.toFloat() / used[it].coerceAtLeast(1)) }
            val weighted = vectors.map { v -> Vector.of(FloatArray(dim) { v[it] * weight[it] }) }
            val mean = FloatArray(dim)
            weighted.forEach { v -> for (d in 0 until dim) mean[d] += v[d] / vectors.size }
            return weighted.map { v -> Vector.of(FloatArray(dim) { v[it] - mean[it] }) }
        }

        /** The mean of a chapter's stretches. */
        fun vector(stretches: List<Vector>): Vector? = stretches.takeIf { it.isNotEmpty() }?.let(::mean)
    }
}
