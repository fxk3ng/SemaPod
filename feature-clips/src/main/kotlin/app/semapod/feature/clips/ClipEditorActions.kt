/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import android.content.Context
import app.semapod.feature.clips.video.AudiogramScene
import java.io.File
import java.io.IOException
import java.net.URI

/* What the clip editor's buttons do (S5-14; saving to a folder S5-14c). */

/** MP3 plays everywhere a clip may be sent; since S5-21 any downloaded episode can give one. */
internal fun defaultFormat(local: String?) = if (local == null) ClipFormat.TEXT else ClipFormat.MP3

/** S5-21: whether an MP3 clip keeps the episode's own frames (MP3 episode, nothing changed) or is encoded. */
internal fun mp3Copied(mp3Episode: Boolean, cut: ClipCut) = mp3Episode && cut.untouched

internal fun facts(localUri: String, durationMs: Long, format: Pair<Int, Int>) = ClipEdit.FileFacts(
    bytes = runCatching { File(URI(localUri)).length() }.getOrDefault(0),
    durationMs = durationMs,
    sampleRate = format.first,
    channels = format.second,
)

/** Where a finished clip goes. */
internal sealed interface ClipTarget {
    data object Share : ClipTarget

    data class Save(val folder: ClipFolder.Folder) : ClipTarget
}

/** What came of making a clip. */
internal sealed interface ClipOutcome {
    data object Shared : ClipOutcome

    data class Saved(val folder: String) : ClipOutcome

    data class Failed(val why: String) : ClipOutcome
}

/** Makes the clip and shares or saves it. */
internal suspend fun deliver(
    context: Context,
    exporter: ClipExporter,
    data: ClipData,
    state: ClipEditorState,
    format: ClipFormat,
    target: ClipTarget,
    art: ClipArt,
): ClipOutcome? {
    val source = data.source ?: return null
    val range = state.committed
    val (chapter, whole) = ClipEdit.chapterOf(data.chapters, range, source.durationMs) ?: (null to false)
    val title = chapter?.title?.takeIf { it.isNotBlank() }
    val clip = Clip(source, title, state.cut(data), format)
    val local = source.localUri
    return try {
        when {
            format == ClipFormat.TEXT -> {
                val text = ClipText.full(source, title, chapter?.summary?.takeIf { whole }, range, data.lines)
                text(context, clip, text, target)
            }

            local == null -> null

            else -> {
                val scene = if (format == ClipFormat.VIDEO) art.scene(source, title, clip.cut, data) else null
                media(context, exporter, clip, local, state, target, scene)
            }
        }
    } catch (e: IOException) {
        ClipOutcome.Failed(e.message ?: e.javaClass.simpleName)
    }
}

private class Clip(val source: ClipSource, val title: String?, val cut: ClipCut, val format: ClipFormat) {
    val range get() = cut.range
    val name get() = ClipText.fileName(source, title, range, format)
    val subject get() = title ?: source.title
}

private suspend fun text(context: Context, clip: Clip, text: String, target: ClipTarget): ClipOutcome = when (target) {
    ClipTarget.Share -> {
        ClipShare.text(context, text, clip.subject)
        ClipOutcome.Shared
    }

    is ClipTarget.Save -> {
        ClipFolder(context).save(target.folder, clip.name, ClipFormat.TEXT.mimeType) {
            it.write(text.toByteArray(Charsets.UTF_8))
        }
        ClipOutcome.Saved(target.folder.name)
    }
}

private suspend fun media(
    context: Context,
    exporter: ClipExporter,
    clip: Clip,
    local: String,
    state: ClipEditorState,
    target: ClipTarget,
    scene: AudiogramScene?,
): ClipOutcome {
    val range = clip.range
    val caption = ClipText.caption(clip.source, clip.title, range)
    val meta = ClipExporter.Meta(
        title = clip.title ?: "${clip.source.title} (${ClipText.clock(range.startMs)})",
        artist = clip.source.podcast,
        album = clip.source.title,
        comment = caption,
        url = clip.source.link ?: clip.source.audioUrl,
    )
    state.progress = 0f
    try {
        val file = exporter.export(local, clip.cut, clip.format, clip.name, meta, scene) { state.progress = it }
        return when (target) {
            ClipTarget.Share -> {
                ClipShare.file(context, file, clip.format, caption, clip.subject)
                ClipOutcome.Shared
            }

            is ClipTarget.Save -> {
                ClipFolder(context).save(target.folder, clip.name, ClipFolder.mimeType(clip.format)) { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                file.delete()
                ClipOutcome.Saved(target.folder.name)
            }
        }
    } finally {
        state.progress = null
    }
}
