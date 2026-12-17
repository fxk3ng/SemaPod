/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Swaps a staged backup in before anything opens the database: call first thing in `Application.onCreate`, before
 * Hilt injects (and before Room, WorkManager or the playback service can touch the DB or the settings).
 *
 * Replacing the DB file under an open Room instance would corrupt it or be overwritten by the next write; doing it
 * at process start avoids both. If the swap fails half-way, the pending folder stays and the next start retries.
 */
object StartupRestore {
    private const val PENDING = "restore-pending"
    private const val STAGING = "restore-staging"

    fun pendingDir(context: Context) = File(context.filesDir, PENDING)

    fun stagingDir(context: Context) = File(context.filesDir, STAGING)

    /** True when a restore was applied. [downloadsDir] holds downloaded audio (not part of backups). */
    fun applyIfPending(context: Context, databaseName: String, downloadsDir: File): Boolean {
        val pending = pendingDir(context)
        val db = File(pending, BackupFormat.DATABASE)
        if (!db.exists()) {
            stagingDir(context).deleteRecursively() // a stage interrupted by process death
            return false
        }
        val target = context.getDatabasePath(databaseName)
        target.parentFile?.mkdirs()
        listOf("", "-wal", "-shm", "-journal").forEach { File(target.path + it).delete() }
        db.copyTo(target, overwrite = true)
        forgetMissingDownloads(target, downloadsDir)
        File(pending, BackupFormat.SETTINGS).takeIf { it.exists() }?.let { settings ->
            SettingsCodec.apply(
                settings.readText(),
                open = { context.getSharedPreferences(it, Context.MODE_PRIVATE) },
                allowed = BackupFormat.PREFERENCE_FILES,
            )
        }
        pending.deleteRecursively()
        return true
    }

    /**
     * Audio isn't in the backup: rows of finished downloads whose file isn't on this phone, and unfinished ones
     * (their WorkManager jobs aren't here either), are dropped so auto-download can fetch them again. REMOVED rows
     * stay; they remember the user deleted an episode.
     */
    private fun forgetMissingDownloads(dbFile: File, downloadsDir: File) {
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { d ->
            val hasTable = d.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'download'", null)
                .use { it.moveToFirst() }
            if (!hasTable) return
            val missing = d.rawQuery("SELECT episodeId, fileName FROM download WHERE state = 'DONE'", null).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val name = if (c.isNull(1)) null else c.getString(1)
                        if (name == null || !File(downloadsDir, name).exists()) add(c.getLong(0))
                    }
                }
            }
            missing.forEach { d.execSQL("DELETE FROM download WHERE episodeId = ?", arrayOf(it)) }
            d.execSQL("DELETE FROM download WHERE state IN ('QUEUED', 'RUNNING', 'FAILED')")
        }
    }
}
