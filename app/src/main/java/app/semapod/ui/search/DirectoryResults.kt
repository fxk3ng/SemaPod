/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import app.semapod.player.discovery.AppleCharts
import app.semapod.player.discovery.IndexPodcast
import app.semapod.player.discovery.PodcastDirectory
import app.semapod.player.discovery.PodcastIndexException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** The podcast directory part of the Search tab (fyyd, Apple, and Podcast Index with a key). */
sealed interface DirectoryResults {
    /** Query too short to send. */
    data object Idle : DirectoryResults

    data object Loading : DirectoryResults

    data class Found(val podcasts: List<IndexPodcast>) : DirectoryResults

    data class Failed(val kind: PodcastIndexException.Kind?) : DirectoryResults

    companion object {
        /** Shorter terms match half the directory and would go out on every keystroke. */
        const val MIN_CHARS = 3
        const val MAX_RESULTS = 20

        /** Apple's top podcasts for [country]: only the country goes out. */
        fun top(charts: AppleCharts, country: String?): Flow<DirectoryResults> = flow {
            emit(Loading)
            emit(
                try {
                    Found(charts.top(country, TOP_COUNT))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PodcastIndexException) {
                    Failed(e.kind)
                },
            )
        }

        private const val TOP_COUNT = 50

        /**
         * Only the search term leaves the phone (CLAUDE.md rule 1: directory search is an allowed call).
         * Podcasts that aren't audio (Podcast Index `medium` = video, music) are dropped.
         */

        fun search(directory: PodcastDirectory, query: String): Flow<DirectoryResults> = flow {
            val term = query.trim()
            when {
                term.length < MIN_CHARS -> emit(Idle)

                else -> {
                    emit(Loading)
                    emit(
                        try {
                            Found(
                                directory.search(term, MAX_RESULTS).filter {
                                    it.medium == null || it.medium == "podcast"
                                },
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: PodcastIndexException) {
                            Failed(e.kind)
                        },
                    )
                }
            }
        }
    }
}
