/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.annotation.StringRes
import app.semapod.R
import app.semapod.player.playback.PodcastPlayback
import app.semapod.sema.core.publisher.PublisherExtras
import app.semapod.sema.core.publisher.RecommendedPodcast
import app.semapod.sema.core.publisher.SupportLink
import app.semapod.sema.core.publisher.SupportLinks
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.sema.data.library.PodcastEntity

/** Everything the podcast page shows, so the screen stays a pure function of it. */
data class PodcastPage(
    val title: String = "",
    val author: String? = null,
    val imageUrl: String? = null,
    val description: String? = null,
    /** S5-56: pages to support the podcast, the publisher's first choice first. */
    val support: List<SupportLink> = emptyList(),
    /** S5-57: podcasts this one recommends. */
    val recommended: List<RecommendedPodcast> = emptyList(),
    val license: String? = null,
    val licenseUrl: String? = null,
    val episodes: List<EpisodeListRow> = emptyList(),
    val autoDownload: Boolean = false,
    val notifyNew: Boolean = false,
    val playHostReads: Boolean = false,
    /** S3-06a "clean up speech". */
    val enhanceSpeech: Boolean = false,
    /** S2-13: downloads of this show are analysed by themselves. */
    val autoAnalyse: Boolean = true,
    /** S5-55: new episodes are downloaded only to be analysed. */
    val analyseOnly: Boolean = false,
    /** S5-08: the show's own speed and skips. */
    val playback: PodcastPlayback = PodcastPlayback(),
    val playingEpisodeId: Long? = null,
    val view: PodcastView = PodcastView(),
) {
    /** [episodes] filtered and sorted as [view] says. */
    val shown: List<EpisodeListRow> get() = view.apply(episodes)
}

/** What the podcast's own row says; empty until it is loaded. */
internal fun podcastPage(podcast: PodcastEntity?) = PodcastPage(
    title = podcast?.let { it.title ?: it.feedUrl }.orEmpty(),
    author = podcast?.author,
    imageUrl = podcast?.imageUrl,
    description = podcast?.description,
    support = SupportLinks.decode(podcast?.supportJson),
    recommended = PublisherExtras.recommended(podcast?.recommendedJson),
    license = podcast?.license,
    licenseUrl = podcast?.licenseUrl,
)

/** The podcast page's episode filter (S1-15). */
enum class EpisodeShow(@StringRes val label: Int) {
    ALL(R.string.podcast_show_all),
    UNPLAYED(R.string.podcast_show_unplayed),
    IN_PROGRESS(R.string.episodes_in_progress),
    DOWNLOADED(R.string.episodes_downloaded),
}

data class PodcastView(val show: EpisodeShow = EpisodeShow.ALL, val oldestFirst: Boolean = false) {
    fun apply(rows: List<EpisodeListRow>): List<EpisodeListRow> {
        val kept = when (show) {
            EpisodeShow.ALL -> rows
            EpisodeShow.UNPLAYED -> rows.filter { !it.played }
            EpisodeShow.IN_PROGRESS -> rows.filter { it.inProgress }
            EpisodeShow.DOWNLOADED -> rows.filter { it.downloadState == DownloadState.DONE }
        }
        // Rows arrive newest first; serial shows are easier from the first episode on.
        return if (oldestFirst) kept.asReversed() else kept
    }
}
