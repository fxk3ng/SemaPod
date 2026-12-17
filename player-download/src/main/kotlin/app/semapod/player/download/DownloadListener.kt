/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

/** Told when an episode's file is complete and in place. Failures are ignored: the download still counts. */
fun interface DownloadListener {
    suspend fun downloaded(episodeId: Long)
}
