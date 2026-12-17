/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import app.semapod.feature.clips.video.AudiogramLook
import app.semapod.feature.clips.video.AudiogramScene
import app.semapod.feature.clips.video.AudiogramWriter
import app.semapod.feature.clips.video.Captions

/** How an audiogram (S4-04) looks: the theme's colours and where the cover comes from. */
internal class ClipArt(val look: AudiogramLook, val cover: suspend () -> Bitmap?) {
    suspend fun scene(source: ClipSource, title: String?, cut: ClipCut, data: ClipData) = AudiogramScene(
        title = title ?: source.title,
        subtitle = listOfNotNull(source.title.takeIf { title != null && it != title }, source.podcast)
            .joinToString(" · "),
        cover = cover(),
        look = look,
        captions = Captions.of(cut, data.words, data.lines),
    )
}

/** The theme's colours for an audiogram; their contrast is the theme's (ADR-025). */
@Composable
internal fun audiogramLook() = MaterialTheme.colorScheme.run {
    AudiogramLook(
        background = surface.toArgb(),
        text = onSurface.toArgb(),
        muted = onSurfaceVariant.toArgb(),
        accent = primary.toArgb(),
        idle = outlineVariant.toArgb(),
    )
}

/** Whether a clip can be made in [format]: the file is here, and a video isn't too long. */
internal fun ClipFormat.possible(downloaded: Boolean, lengthMs: Long) = when (this) {
    ClipFormat.TEXT -> true
    ClipFormat.VIDEO -> downloaded && lengthMs <= AudiogramWriter.MAX_MS
    else -> downloaded
}
