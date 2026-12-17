/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import app.semapod.sema.data.SemaPodDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Why a file can't be restored; the UI maps each to a message. */
enum class RestoreProblem { NOT_A_BACKUP, NEWER_APP, DAMAGED }

sealed interface StageResult {
    /** Staged and validated; [StartupRestore] swaps it in at the next app start. */
    data class Ready(val manifest: BackupManifest) : StageResult

    data class Rejected(val problem: RestoreProblem, val detail: String) : StageResult
}

/**
 * Writes backups and stages restores (PLAN S1-09, ADR-010). Nothing here talks to the network: the user picks the
 * file location through the Storage Access Framework, and the bytes go only there.
 */
class BackupManager(
    private val context: Context,
    private val db: SemaPodDatabase,
    private val appVersion: String,
    private val opml: suspend () -> String,
    private val nowMs: () -> Long,
) {
    /** Writes a complete backup to [out] (the caller closes it). */
    suspend fun write(out: OutputStream): BackupManifest = withContext(Dispatchers.IO) {
        val copy = File(context.cacheDir, "backup-${nowMs()}.db")
        copy.delete()
        try {
            val sqlite = db.openHelper.writableDatabase
            // A transaction-consistent copy, WAL included, while the app keeps running.
            sqlite.execSQL("VACUUM INTO ?", arrayOf(copy.path))
            val manifest = BackupManifest(
                format = BackupFormat.VERSION,
                schemaVersion = sqlite.version,
                appVersion = appVersion,
                createdAtMs = nowMs(),
                podcasts = count(copy, "podcast"),
                episodes = count(copy, "episode"),
            )
            val settings = SettingsCodec.encode(
                BackupFormat.PREFERENCE_FILES.associateWith {
                    context.getSharedPreferences(it, Context.MODE_PRIVATE).all
                },
            )
            ZipOutputStream(out).apply {
                entry(BackupFormat.MANIFEST) { it.write(manifest.toJson().encodeToByteArray()) }
                entry(BackupFormat.DATABASE) { z -> copy.inputStream().use { it.copyTo(z) } }
                entry(BackupFormat.SETTINGS) { it.write(settings.encodeToByteArray()) }
                entry(BackupFormat.OPML) { it.write(opml().encodeToByteArray()) }
                finish()
            }
            manifest
        } finally {
            copy.delete()
        }
    }

    /**
     * Reads a backup from [input] into a staging folder and validates it: manifest present and supported, DB
     * schema not newer than this app's, SQLite integrity check ok. On success the restore is pending until the
     * app restarts ([StartupRestore]); [discardPending] cancels it.
     */
    suspend fun stage(input: InputStream): StageResult = withContext(Dispatchers.IO) {
        val staging = StartupRestore.stagingDir(context).apply { deleteRecursively() }
        staging.mkdirs()
        val result = try {
            unzip(input, staging)
            validate(staging)
        } catch (e: ZipException) {
            StageResult.Rejected(RestoreProblem.NOT_A_BACKUP, "zip: ${e.message}")
        } catch (e: IOException) {
            StageResult.Rejected(RestoreProblem.DAMAGED, "io: ${e.message}")
        }
        if (result is StageResult.Ready) {
            discardPending()
            if (!staging.renameTo(StartupRestore.pendingDir(context))) {
                staging.deleteRecursively()
                return@withContext StageResult.Rejected(RestoreProblem.DAMAGED, "could not move staged backup")
            }
        } else {
            staging.deleteRecursively()
        }
        result
    }

    fun discardPending() {
        StartupRestore.pendingDir(context).deleteRecursively()
    }

    private fun validate(dir: File): StageResult {
        val manifest = File(dir, BackupFormat.MANIFEST).takeIf { it.exists() }?.readText()?.let(BackupManifest::parse)
        val dbFile = File(dir, BackupFormat.DATABASE)
        val current = db.openHelper.readableDatabase.version
        return when {
            manifest == null || !dbFile.exists() -> StageResult.Rejected(RestoreProblem.NOT_A_BACKUP, "no manifest/db")

            manifest.format > BackupFormat.VERSION || manifest.schemaVersion > current ->
                StageResult.Rejected(
                    RestoreProblem.NEWER_APP,
                    "format ${manifest.format}, schema ${manifest.schemaVersion}",
                )

            else -> checkDatabase(dbFile, manifest.schemaVersion)?.let {
                StageResult.Rejected(RestoreProblem.DAMAGED, it)
            }
                ?: StageResult.Ready(manifest)
        }
    }

    /** Null when [file] is an intact SemaPod DB of [schema]; otherwise what's wrong. */
    private fun checkDatabase(file: File, schema: Int): String? = try {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            val integrity = d.rawQuery("PRAGMA integrity_check", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            val hasLibrary = d.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'podcast'", null)
                .use { it.moveToFirst() }
            when {
                integrity != "ok" -> "integrity: $integrity"
                d.version != schema -> "schema ${d.version} != manifest $schema"
                !hasLibrary -> "no podcast table"
                else -> null
            }
        }
    } catch (e: SQLiteException) {
        "sqlite: ${e.message}"
    }

    /** Only known entry names are written, so a crafted zip can't place files elsewhere ("zip slip"). */
    private fun unzip(input: InputStream, dir: File) {
        ZipInputStream(input).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                if (entry.isDirectory || entry.name !in BackupFormat.ENTRIES) return@forEach
                File(dir, entry.name).outputStream().use { out -> copyLimited(zip, out) }
            }
        }
    }

    private fun copyLimited(from: InputStream, to: OutputStream) {
        val buf = ByteArray(BUFFER)
        var total = 0L
        while (true) {
            val n = from.read(buf)
            if (n < 0) break
            total += n
            if (total >
                BackupFormat.MAX_ENTRY_BYTES
            ) {
                throw IOException("entry larger than ${BackupFormat.MAX_ENTRY_BYTES}")
            }
            to.write(buf, 0, n)
        }
    }

    private fun count(file: File, table: String): Int =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            d.rawQuery("SELECT COUNT(*) FROM $table", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }

    private inline fun ZipOutputStream.entry(name: String, body: (OutputStream) -> Unit) {
        putNextEntry(ZipEntry(name))
        body(this)
        closeEntry()
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}
