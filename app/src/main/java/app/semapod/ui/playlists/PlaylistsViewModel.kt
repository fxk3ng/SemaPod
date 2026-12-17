/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.sema.data.playback.PlaylistEntity
import app.semapod.sema.data.playback.PlaylistSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** S5-16: the listener's playlists, beside the one play queue. */
@HiltViewModel
class PlaylistsViewModel @Inject constructor(db: SemaPodDatabase) : ViewModel() {
    private val dao = db.playlistDao()
    private val lists = db.episodeListDao()

    val playlists: StateFlow<List<PlaylistSummary>?> =
        dao.observePlaylists().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    fun playlist(id: Long): Flow<PlaylistEntity?> = dao.observePlaylist(id)

    fun episodes(id: Long): Flow<List<EpisodeListRow>> = lists.observePlaylist(id)

    fun membership(episodeId: Long): Flow<Set<Long>> = dao.observeMembership(episodeId).map { it.toSet() }

    /** A new playlist, with [episodeId] in it when one was being added. */
    fun create(name: String, episodeId: Long? = null) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val id = dao.create(name.trim(), now)
            episodeId?.let { dao.add(id, it, now) }
        }
    }

    fun rename(id: Long, name: String) {
        viewModelScope.launch { dao.rename(id, name.trim()) }
    }

    fun delete(id: Long) {
        viewModelScope.launch { dao.delete(id) }
    }

    fun setMember(playlistId: Long, episodeId: Long, member: Boolean) {
        viewModelScope.launch {
            if (member) {
                dao.add(
                    playlistId,
                    episodeId,
                    System.currentTimeMillis(),
                )
            } else {
                dao.remove(playlistId, episodeId)
            }
        }
    }

    fun reorder(playlistId: Long, episodeIds: List<Long>) {
        viewModelScope.launch { dao.reorder(playlistId, episodeIds) }
    }

    private companion object {
        const val STOP_MS = 5_000L
    }
}

/** What the playlist page can do besides playing: its episodes and the playlist itself. */
data class PlaylistActions(
    val remove: (episodeId: Long) -> Unit = {},
    val reorder: (episodeIds: List<Long>) -> Unit = {},
    val rename: (String) -> Unit = {},
    val delete: () -> Unit = {},
)
