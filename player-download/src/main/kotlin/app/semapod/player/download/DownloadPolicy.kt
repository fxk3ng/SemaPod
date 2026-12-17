/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import app.semapod.sema.data.download.AutoDownloadCandidate
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.download.StoredDownload

/** Download rules as pure functions (ADR-008). */
object DownloadPolicy {
    /**
     * Per auto-download podcast, the newest [keepPerPodcast] unplayed episodes are the "slots". An episode the
     * user deleted (REMOVED) still takes its slot, so deleting one doesn't pull in an older one.
     * [candidates] must be newest first per podcast (as the DAO returns them).
     */
    fun autoSlots(candidates: List<AutoDownloadCandidate>, keepPerPodcast: Int): List<AutoDownloadCandidate> =
        candidates.filter { !it.played }.groupBy { it.podcastId }.values.flatMap { it.take(keepPerPodcast) }

    /** Slots that still need fetching: never tried, or failed before (auto retries are cheap after a refresh). */
    fun toEnqueue(slots: List<AutoDownloadCandidate>): List<Long> = slots
        .filter { it.downloadState == null || it.downloadState == DownloadState.FAILED }
        .map { it.episodeId }

    /**
     * Which stored files to delete, in this order, never touching [protectedIds] (the queue):
     * 1. played episodes, if [deleteAfterPlayed];
     * 2. auto-downloads that dropped out of their podcast's slots ([autoKeep]);
     * 3. while over [limitBytes]: played, then auto by oldest publish date, then manual by oldest completion.
     */
    fun evictions(
        stored: List<StoredDownload>,
        limitBytes: Long?,
        deleteAfterPlayed: Boolean,
        autoKeep: Set<Long>,
        protectedIds: Set<Long>,
    ): List<Long> {
        val evictable = stored.filter { it.episodeId !in protectedIds }
        val out = LinkedHashSet<Long>()
        if (deleteAfterPlayed) evictable.filter { it.played }.forEach { out += it.episodeId }
        evictable.filter { it.auto && !it.played && it.episodeId !in autoKeep }.forEach { out += it.episodeId }
        if (limitBytes != null) {
            var used = stored.sumOf { it.bytes } - stored.filter { it.episodeId in out }.sumOf { it.bytes }
            for (d in limitOrder(evictable)) {
                if (used <= limitBytes) break
                if (out.add(d.episodeId)) used -= d.bytes
            }
        }
        return out.toList()
    }

    /** Who goes first when over the limit: played, then auto by oldest publish date, then manual by oldest. */
    private fun limitOrder(evictable: List<StoredDownload>): List<StoredDownload> =
        evictable.filter { it.played }.sortedBy { it.completedMs ?: 0 } +
            evictable.filter { it.auto && !it.played }.sortedBy { it.pubDateMs ?: 0 } +
            evictable.filter { !it.auto && !it.played }.sortedBy { it.completedMs ?: 0 }

    /** File name for an episode: id plus an extension guessed from the URL or MIME type (players sniff anyway). */
    fun fileName(episodeId: Long, url: String, mimeType: String?): String {
        val fromUrl = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
            .substringAfterLast('.', "").lowercase().takeIf { it in KNOWN_EXTENSIONS }
        val fromMime = when (mimeType?.lowercase()?.substringBefore(';')?.trim()) {
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/mp4", "audio/x-m4a", "audio/aac" -> "m4a"
            "audio/ogg", "audio/opus" -> "ogg"
            "video/mp4" -> "mp4"
            else -> null
        }
        return "$episodeId.${fromUrl ?: fromMime ?: "audio"}"
    }

    private val KNOWN_EXTENSIONS = setOf("mp3", "m4a", "m4b", "aac", "mp4", "ogg", "oga", "opus", "flac", "wav")
}
