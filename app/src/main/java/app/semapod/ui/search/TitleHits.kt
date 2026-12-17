/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import app.semapod.sema.core.search.TitleMatch
import app.semapod.sema.data.library.EpisodeTitleRow
import app.semapod.sema.data.library.PodcastWithCount

/** Subscriptions and episodes whose titles match a query ([TitleMatch]). */
data class TitleHits(
    val podcasts: List<PodcastWithCount> = emptyList(),
    val episodes: List<EpisodeTitleRow> = emptyList(),
) {
    val isEmpty: Boolean get() = podcasts.isEmpty() && episodes.isEmpty()

    companion object {
        const val MAX_EPISODES = 40

        /**
         * Podcasts match on title or author; episodes on their title. Best score first, then the newest episode;
         * at most [MAX_EPISODES] episodes (a common word would otherwise list half the library).
         */
        fun find(query: String, podcasts: List<PodcastWithCount>, episodes: List<EpisodeTitleRow>): TitleHits {
            val words = TitleMatch.words(query)
            if (words.isEmpty()) return TitleHits()
            val shows = podcasts
                .map {
                    it to TitleMatch.score(listOfNotNull(it.title ?: it.feedUrl, it.author).joinToString(" "), words)
                }
                .filter { it.second > 0 }
                .sortedWith(compareByDescending<Pair<PodcastWithCount, Int>> { it.second }.thenBy { it.first.title })
                .map { it.first }
            val eps = episodes
                .map { it to TitleMatch.score(it.title, words) }
                .filter { it.second > 0 }
                .sortedWith(
                    compareByDescending<Pair<EpisodeTitleRow, Int>> { it.second }
                        .thenByDescending { it.first.pubDateMs ?: Long.MIN_VALUE },
                )
                .take(MAX_EPISODES)
                .map { it.first }
            return TitleHits(shows, eps)
        }
    }
}
