/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Hands a clip to Android's share sheet (S5-14). Nothing leaves the phone unless the listener picks an app there
 * (CLAUDE.md rule 1); the file goes out through a FileProvider grant for that one share.
 */
object ClipShare {
    fun authority(context: Context) = "${context.packageName}.clips"

    fun file(context: Context, file: File, format: ClipFormat, caption: String, subject: String) {
        val uri = FileProvider.getUriForFile(context, authority(context), file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(format.mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, caption)
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The chooser's preview and the target both need the grant; ClipData carries it to both.
        send.clipData = ClipData.newRawUri(file.name, uri)
        start(context, send, subject)
    }

    fun text(context: Context, text: String, subject: String) {
        start(
            context,
            Intent(
                Intent.ACTION_SEND,
            ).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, subject),
            subject,
        )
    }

    private fun start(context: Context, send: Intent, title: String) {
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
