/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ads

import app.semapod.player.playback.OpenedAudio
import app.semapod.player.playback.PlayedAudio
import app.semapod.sema.core.ads.SponsorChapters
import app.semapod.sema.core.pipeline.stages.AnalysedAudio
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.publisher.PublisherChapterEntity
import app.semapod.sema.data.sem.SemAdEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton

/** An ad on the timeline (S3-02): [skip] when the player may jump over it, otherwise it is only marked. */
data class AdMark(val startMs: Long, val endMs: Long, val skip: Boolean, val inserted: Boolean)

/**
 * Which ads are marked and which may be skipped; the player's skip list and the seek bar's markers read the same
 * rule, so a marker's colour always matches what playback does.
 * - Detected ads skip only where the edges were measured (confidence ≥ [MIN_CONFIDENCE]): an unconverged
 *   insertion's bounds may include content, and skipping content is worse than hearing an ad.
 * - Publisher chapters titled as sponsor blocks ([SponsorChapters]) need no analysis, so they work for streams.
 * - "Support the creator" (per podcast): host reads and sponsor chapters play; inserted ads still skip, they pay
 *   the network, not the show.
 * - S5-26: detected ads skip only in the copy of the audio that was analysed ([AudioMatch]); in another (a stream
 *   after the download was deleted, where inserted ads may have other lengths) they are only marked.
 */
object AdRules {
    const val MIN_CONFIDENCE = 0.8f

    fun marks(
        ads: List<SemAdEntity>,
        chapters: List<PublisherChapterEntity>,
        playHostReads: Boolean,
        sameAudio: Boolean = true,
    ): List<AdMark> {
        val detected = ads.map {
            val inserted = it.type == AdType.DAI
            AdMark(
                startMs = it.startMs,
                endMs = it.endMs,
                skip = sameAudio && it.confidence >= MIN_CONFIDENCE && (inserted || !playHostReads),
                inserted = inserted,
            )
        }
        val sponsor = SponsorChapters.find(chapters.map { SponsorChapters.Chapter(it.startMs, it.endMs, it.title) })
            .map { AdMark(it.startMs, it.endMs, skip = !playHostReads, inserted = false) }
        return (detected + sponsor).sortedBy { it.startMs }
    }
}

/**
 * S5-26 (ADR-023): is the audio that plays the copy the analysis heard? Compared by length in bytes, the one
 * thing that tells two fetches of a stream with other inserted ads apart.
 */
object AudioMatch {
    /**
     * [analysed]: the analysed copy's length (null for analyses older than S5-26, which only ever ran on a
     * download). [opened]: what the player last opened. Before it opened anything, the download is what will play.
     */
    fun same(analysed: Long?, opened: OpenedAudio?, downloadedBytes: Long?): Boolean {
        val played = opened ?: downloadedBytes?.let { OpenedAudio(it, local = true) } ?: return false
        return if (analysed == null) played.local else analysed == played.bytes
    }
}

/** [AdRules] applied to an episode, live. */
@Singleton
class AdMarksSource @Inject constructor(private val db: SemaPodDatabase, private val playedAudio: PlayedAudio) {
    fun observe(episodeId: Long): Flow<List<AdMark>> = combine(
        db.semDao().observeAds(episodeId),
        db.publisherDao().observeChapters(episodeId),
        db.newEpisodeDao().observePlayHostReadsOfEpisode(episodeId),
        sameAudio(episodeId),
    ) { ads, chapters, playHostReads, same ->
        AdRules.marks(ads, chapters, playHostReads == true, same)
    }

    private fun sameAudio(episodeId: Long): Flow<Boolean> = combine(
        db.semDao().observeArtifact(episodeId, AnalysedAudio.KEY),
        playedAudio.observe(episodeId),
        db.downloadDao().observeDoneBytes(episodeId),
    ) { analysed, opened, downloaded -> AudioMatch.same(AnalysedAudio.decode(analysed), opened, downloaded) }
        .distinctUntilChanged()
}
