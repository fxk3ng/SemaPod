/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.clips

import app.semapod.feature.clips.ClipFades
import app.semapod.feature.clips.ClipRange
import app.semapod.feature.clips.ClipSource
import app.semapod.feature.clips.ClipText
import app.semapod.feature.clips.KeptClip
import app.semapod.sema.data.playback.ClipEntity
import app.semapod.sema.data.playback.ClipRow

// S4-05: the clip library's rows: between the database and the editor, found by words, put into text.

internal fun ClipEntity.kept() = KeptClip(
    id = id,
    range = ClipRange(startMs, endMs),
    title = title,
    note = note,
    tags = KeptClip.tags(tags),
    fades = ClipFades(fadeInMs, fadeOutMs),
    processed = processed,
    withoutAds = withoutAds,
)

internal fun KeptClip.entity(episodeId: Long, createdMs: Long) = ClipEntity(
    id = id,
    episodeId = episodeId,
    startMs = range.startMs,
    endMs = range.endMs,
    title = title,
    note = note,
    tags = tags.joinToString(","),
    fadeInMs = fades.inMs,
    fadeOutMs = fades.outMs,
    processed = processed,
    withoutAds = withoutAds,
    createdMs = createdMs,
)

/** The clips that have every word of [query] in their name, note, tags, episode or podcast. "#Brot" is a tag only. */
internal fun List<ClipRow>.matching(query: String): List<ClipRow> {
    val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() && it != "#" }
    if (words.isEmpty()) return this
    return filter { row ->
        val tags = KeptClip.tags(row.clip.tags).map { it.lowercase() }
        val text = listOfNotNull(row.clip.title, row.clip.note, row.clip.tags, row.episodeTitle, row.podcastTitle)
            .joinToString("\n").lowercase()
        words.all { w -> if (w.startsWith("#")) tags.any { it.startsWith(w.drop(1)) } else w in text }
    }
}

/** "12:34–13:10 (0:36)". */
internal fun ClipRow.times() =
    "${ClipText.clock(clip.startMs)}–${ClipText.clock(clip.endMs)} (${ClipText.clock(clip.endMs - clip.startMs)})"

/** The clip as text: name, episode, podcast, times, the publisher's link. */
internal fun ClipRow.caption(): String = ClipText.caption(
    ClipSource(
        episodeId = clip.episodeId,
        title = episodeTitle.orEmpty(),
        podcast = podcastTitle,
        link = link,
        audioUrl = audioUrl,
        localUri = null,
        durationMs = durationMs ?: clip.endMs,
    ),
    clip.title,
    ClipRange(clip.startMs, clip.endMs),
)
