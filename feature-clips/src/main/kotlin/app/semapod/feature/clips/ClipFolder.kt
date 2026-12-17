/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

/**
 * The folder clips are saved to (S5-14c), chosen once with the system's folder picker. The app keeps a lasting
 * grant to that folder only; no storage permission. The choice stays on the phone (shared preferences).
 */
class ClipFolder(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** A chosen folder (a document tree) and its name to show. */
    data class Folder(val tree: Uri, val name: String)

    /** The chosen folder, while the grant to it lasts (it ends when the folder is deleted or access revoked). */
    fun current(): Folder? {
        val tree = prefs.getString(KEY, null)?.toUri() ?: return null
        val granted = resolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission }
        return if (granted) Folder(tree, name(tree) ?: tree.lastPathSegment.orEmpty()) else null
    }

    /** Keeps [tree] (from the folder picker) for good and lets go of the folder before. */
    fun choose(tree: Uri): Folder? {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(tree, flags)
        prefs.getString(KEY, null)?.toUri()?.takeIf { it != tree }?.let { old ->
            runCatching { resolver.releasePersistableUriPermission(old, flags) }
        }
        prefs.edit { putString(KEY, tree.toString()) }
        return current()
    }

    /** Writes a new file [name] into [folder]; the folder's app renames it if the name is taken. */
    suspend fun save(folder: Folder, name: String, mimeType: String, write: (OutputStream) -> Unit): Uri =
        withContext(Dispatchers.IO) {
            val dir = DocumentsContract.buildDocumentUriUsingTree(
                folder.tree,
                DocumentsContract.getTreeDocumentId(folder.tree),
            )
            val doc = DocumentsContract.createDocument(resolver, dir, mimeType, name)
                ?: throw IOException("the folder took no new file")
            try {
                (resolver.openOutputStream(doc) ?: throw IOException("can't write to the folder")).use(write)
            } catch (e: IOException) {
                runCatching { DocumentsContract.deleteDocument(resolver, doc) }
                throw e
            }
            doc
        }

    private fun name(tree: Uri): String? = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    companion object {
        private const val PREFS = "clips"
        private const val KEY = "folder"

        /**
         * The MIME type to create [format]'s file with. WAV goes as `audio/x-wav`, the type Android's own table
         * gives `.wav`; with another type the folder's app may append a second extension.
         */
        fun mimeType(format: ClipFormat) = if (format == ClipFormat.WAV) "audio/x-wav" else format.mimeType
    }
}
