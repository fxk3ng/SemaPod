/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.library

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** S2-13: whether a podcast's downloads are analysed by themselves (`podcast.autoAnalyse`, on by default). */
@Dao
interface AutoAnalysisDao {
    /** Off also ends [setAnalyseOnly]: nothing would be downloaded for. */
    @Query("UPDATE podcast SET autoAnalyse = :enabled, analyseOnly = analyseOnly AND :enabled WHERE id = :podcastId")
    suspend fun setAutoAnalyse(podcastId: Long, enabled: Boolean)

    @Query("SELECT autoAnalyse FROM podcast WHERE id = :podcastId")
    fun observeAutoAnalyse(podcastId: Long): Flow<Boolean?>

    /**
     * S5-55: downloading new episodes only to analyse them. It needs the automatic analysis and takes the place of
     * the automatic download, which would keep the files.
     */
    @Query(
        "UPDATE podcast SET analyseOnly = :enabled, autoAnalyse = autoAnalyse OR :enabled, " +
            "autoDownload = autoDownload AND NOT :enabled WHERE id = :podcastId",
    )
    suspend fun setAnalyseOnly(podcastId: Long, enabled: Boolean)

    @Query("SELECT analyseOnly FROM podcast WHERE id = :podcastId")
    fun observeAnalyseOnly(podcastId: Long): Flow<Boolean?>

    /** The switch of the podcast [episodeId] belongs to; null for an unknown episode. */
    @Query("SELECT p.autoAnalyse FROM episode e JOIN podcast p ON p.id = e.podcastId WHERE e.id = :episodeId")
    suspend fun autoAnalyseOfEpisode(episodeId: Long): Boolean?
}
