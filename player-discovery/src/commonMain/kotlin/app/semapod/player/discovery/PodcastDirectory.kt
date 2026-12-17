/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * A podcast directory that finds feeds by search term: fyyd, Apple's iTunes Search, Podcast Index (CLAUDE.md
 * rule 1). Only the term (and Apple's store country) goes out. Failures throw [PodcastIndexException], whose
 * [PodcastIndexException.Kind] all directories share.
 */
fun interface PodcastDirectory {
    suspend fun search(term: String, max: Int): List<IndexPodcast>

    companion object {
        /** The directories without an API key, plus Podcast Index when this build has its key. */
        fun standard(
            transport: HttpTransport,
            userAgent: String,
            appleCountry: String?,
            podcastIndex: PodcastIndex?,
        ): PodcastDirectory = MergedDirectory(
            listOfNotNull(
                AppleDirectory(transport, userAgent, appleCountry),
                FyydDirectory(transport, userAgent),
                podcastIndex?.let { index -> PodcastDirectory { term, max -> index.search(term, max) } },
            ),
        )
    }
}

/**
 * Asks every directory at once and interleaves their rankings (1st of each, then 2nd …), so no directory's
 * order dominates. A feed listed by several appears once, where it ranks best. One directory failing costs only
 * its results; all failing throws the first failure.
 */
class MergedDirectory(private val directories: List<PodcastDirectory>) : PodcastDirectory {
    override suspend fun search(term: String, max: Int): List<IndexPodcast> {
        val answers = coroutineScope {
            directories.map { d -> async { runCatchingDirectory { d.search(term, max) } } }.awaitAll()
        }
        val lists = answers.mapNotNull { it.getOrNull() }
        if (lists.isEmpty() && answers.isNotEmpty()) throw answers.firstNotNullOf { it.exceptionOrNull() }
        val seen = mutableSetOf<String>()
        return (0 until (lists.maxOfOrNull { it.size } ?: 0))
            .flatMap { rank -> lists.mapNotNull { it.getOrNull(rank) } }
            .filter { seen.add(feedKey(it.feedUrl)) }
            .take(max)
    }

    private suspend fun runCatchingDirectory(block: suspend () -> List<IndexPodcast>) = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: PodcastIndexException) {
        Result.failure(e)
    }

    companion object {
        /** The same feed as listed by different directories: scheme, "www.", case and trailing slash differ. */
        fun feedKey(url: String): String = url.trim().lowercase()
            .substringAfter("://")
            .removePrefix("www.")
            .trimEnd('/')
    }
}
