/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.clips

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.feature.clips.ClipData
import app.semapod.feature.clips.ClipEditorScreen
import app.semapod.feature.clips.ClipRange
import app.semapod.feature.clips.KeptClip
import app.semapod.player.playback.PlayerUiState
import app.semapod.ui.common.Artwork
import app.semapod.ui.library.DownloadsViewModel
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.launch

/** What the clip editor opens on: a stretch of an episode, or a kept clip (S4-05), then with its own stretch. */
data class ClipStart(
    val episodeId: Long,
    val startMs: Long,
    val endMs: Long,
    /** The player's when it has the episode, else looked up. */
    val durationMs: Long? = null,
    val keptId: Long? = null,
) {
    fun save() = longArrayOf(episodeId, startMs, endMs, durationMs ?: NONE, keptId ?: NONE)

    companion object {
        private const val NONE = -1L

        fun of(saved: LongArray): ClipStart {
            val (episode, start, end, duration, kept) = saved
            return ClipStart(episode, start, end, duration.takeIf { it != NONE }, kept.takeIf { it != NONE })
        }
    }
}

/** [ClipStart] looked up: the stretch, the episode's length and cover, and the kept clip if it is one. */
data class OpenClip(val range: ClipRange, val durationMs: Long, val imageUrl: String?, val kept: KeptClip?)

/** S5-14: cut and share, over whatever was open. */
@Composable
internal fun ClipOverlay(
    start: ClipStart,
    player: PlayerUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ClipViewModel = hiltViewModel(),
    downloads: DownloadsViewModel = hiltViewModel(),
) {
    BackHandler(onBack = onBack)
    // Kept for the first time here, it is that clip from then on: keeping again changes it.
    var keptId by rememberSaveable(start) { mutableStateOf(start.keptId) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val open by produceState<OpenClip?>(null, start, keptId) { value = viewModel.open(start.copy(keptId = keptId)) }
    val clip = open ?: return
    val data by remember(start.episodeId, clip.durationMs) { viewModel.data(start.episodeId, clip.durationMs) }
        .collectAsStateWithLifecycle(ClipData())
    val here = player.episodeId == start.episodeId
    ClipEditorScreen(
        data = data,
        initial = clip.range,
        playerPositionMs = player.positionMs.takeIf { here },
        onDownload = { downloads.actions.download(start.episodeId) },
        onBack = onBack,
        modifier = modifier,
        artwork = { m -> Artwork(player.artworkUri.takeIf { here } ?: clip.imageUrl, ART, m) },
        kept = clip.kept,
        cover = { loadCover(context, player.artworkUri.takeIf { here } ?: clip.imageUrl) },
        onKeep = { scope.launch { keptId = viewModel.keep(start.episodeId, it) } },
    )
}

/** The cover for a video (S4-04), from the same cache as every other picture; null when there is none. */
private suspend fun loadCover(context: Context, url: String?): Bitmap? {
    if (url.isNullOrBlank()) return null
    // Drawn on a plain canvas, which takes no hardware bitmaps.
    val request = ImageRequest.Builder(context).data(url).size(COVER_PX).allowHardware(false).build()
    return SingletonImageLoader.get(context).execute(request).image?.toBitmap()
}

private const val COVER_PX = 600

/** The cover in the clip editor's heading. */
private val ART = 56.dp
