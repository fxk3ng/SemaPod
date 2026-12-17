/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.semapod.sema.data.playback.PlaybackDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Resumes episodes the queue moves on to. ExoPlayer starts every later playlist item at 0; only the item a
 * play command names gets its saved position (PlaybackService.onSetMediaItems). Playing B puts the earlier
 * episode A behind it in the queue, so when B ended or the listener pressed next, A restarted from the
 * beginning (Felix, 2026-12-06). Same rule as an explicit play: [ProgressPolicy.resumePositionMs].
 */
class ResumeOnAdvance(
    private val player: Player,
    private val dao: PlaybackDao,
    /** Runs on the player's thread (the service's main scope). */
    private val scope: CoroutineScope,
) : Player.Listener {
    fun attach() = player.addListener(this)

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
            reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
        ) {
            return
        }
        val id = mediaItem?.mediaId?.toLongOrNull() ?: return
        scope.launch {
            val state = dao.state(id)
            val resumeMs = ProgressPolicy.resumePositionMs(state?.positionMs, state?.completed ?: false)
            // Still on that episode, and the listener hasn't moved past the resume point meanwhile.
            if (resumeMs > 0 && player.currentMediaItem?.mediaId == mediaItem.mediaId &&
                player.currentPosition < resumeMs
            ) {
                player.seekTo(resumeMs)
            }
        }
    }
}
