/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ads

import app.semapod.ai.api.TimeRange
import app.semapod.player.playback.OpenedAudio
import app.semapod.player.playback.PlayedAudio
import app.semapod.sema.core.ads.SponsorChapters
import app.semapod.sema.core.ads.StreamMap
import app.semapod.sema.core.ads.StreamMatch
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
 * - S5-71 (ADR-034): unless that stream was matched to the analysed copy by sound ([StreamMap]): then the ads move
 *   to their place in the stream and skip, the stream's own inserted ads skip as inserted, and ads past the part
 *   matched so far are marked where the last shift puts them.
 */
object AdRules {
    const val MIN_CONFIDENCE = 0.8f

    fun marks(
        ads: List<SemAdEntity>,
        chapters: List<PublisherChapterEntity>,
        playHostReads: Boolean,
        sameAudio: Boolean = true,
        stream: StreamMap? = null,
    ): List<AdMark> {
        val own = ads.map {
            val inserted = it.type == AdType.DAI
            AdMark(
                startMs = it.startMs,
                endMs = it.endMs,
                skip = it.confidence >= MIN_CONFIDENCE && (inserted || !playHostReads),
                inserted = inserted,
            )
        }
        val detected = when {
            sameAudio -> own
            stream != null -> inStream(own, stream)
            else -> own.map { it.copy(skip = false) }
        }
        val sponsor = SponsorChapters.find(chapters.map { SponsorChapters.Chapter(it.startMs, it.endMs, it.title) })
            .map { AdMark(it.startMs, it.endMs, skip = !playHostReads, inserted = false) }
        return (detected + sponsor).sortedBy { it.startMs }
    }

    private fun inStream(marks: List<AdMark>, stream: StreamMap): List<AdMark> {
        val last = stream.pieces.lastOrNull()
        val matched = stream.ads(
            marks,
            range = { TimeRange(it.startMs, it.endMs) },
            moved = { mark, at -> mark.copy(startMs = at.startMs, endMs = at.endMs) },
            inserted = { AdMark(it.startMs, it.endMs, skip = true, inserted = true) },
        )
        if (stream.complete || last == null) return matched
        val ahead = marks.filter { it.startMs >= last.analysedEndMs }
            .map { it.copy(startMs = it.startMs + last.shiftMs, endMs = it.endMs + last.shiftMs, skip = false) }
        return matched + ahead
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
        playing(episodeId),
    ) { ads, chapters, playHostReads, playing ->
        AdRules.marks(ads, chapters, playHostReads == true, playing.same, playing.stream)
    }

    /** Whether the copy that plays is the analysed one, and else its match ([StreamMap]) when it is that stream. */
    private data class Playing(val same: Boolean, val stream: StreamMap?)

    private fun playing(episodeId: Long): Flow<Playing> = combine(
        db.semDao().observeArtifact(episodeId, AnalysedAudio.KEY),
        playedAudio.observe(episodeId),
        db.downloadDao().observeDoneBytes(episodeId),
        db.semDao().observeArtifact(episodeId, StreamMatch.MAP_KEY),
    ) { analysed, opened, downloaded, map ->
        val same = AudioMatch.same(AnalysedAudio.decode(analysed), opened, downloaded)
        val stream = StreamMap.decode(map)?.takeIf {
            !same && opened != null && !opened.local &&
                it.bytes == opened.bytes
        }
        Playing(same, stream)
    }.distinctUntilChanged()
}
