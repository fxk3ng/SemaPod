/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.MainActivity
import app.semapod.player.backup.BackupManager
import app.semapod.player.backup.BackupManifest
import app.semapod.player.backup.RestoreProblem
import app.semapod.player.backup.StageResult
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

sealed interface BackupUiState {
    data object Idle : BackupUiState

    data object Working : BackupUiState

    data class Saved(val manifest: BackupManifest) : BackupUiState

    data object WriteFailed : BackupUiState

    /** Staged and valid; waiting for the user to confirm the replace + restart. */
    data class ConfirmRestore(val manifest: BackupManifest) : BackupUiState

    data class Rejected(val problem: RestoreProblem) : BackupUiState
}

@HiltViewModel
class BackupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val manager: BackupManager,
) : ViewModel() {
    private val mutableState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val state: StateFlow<BackupUiState> = mutableState.asStateFlow()

    fun backup(uri: Uri) = run {
        val manifest = withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri, "wt")?.use { manager.write(it) }
        }
        manifest?.let { BackupUiState.Saved(it) } ?: BackupUiState.WriteFailed
    }

    fun stage(uri: Uri) = run {
        val result =
            withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { manager.stage(it) } }
        when (result) {
            is StageResult.Ready -> BackupUiState.ConfirmRestore(result.manifest)
            is StageResult.Rejected -> BackupUiState.Rejected(result.problem)
            null -> BackupUiState.Rejected(RestoreProblem.DAMAGED)
        }
    }

    fun cancelRestore() {
        manager.discardPending()
        mutableState.value = BackupUiState.Idle
    }

    /** The staged backup is applied by the next process start, before the DB opens; so restart now. */
    fun restartToRestore() {
        val intent = Intent.makeRestartActivityTask(ComponentName(context, MainActivity::class.java))
        context.startActivity(intent)
        Runtime.getRuntime().exit(0)
    }

    fun dismiss() {
        mutableState.value = BackupUiState.Idle
    }

    private fun run(block: suspend () -> BackupUiState) {
        if (mutableState.value == BackupUiState.Working) return
        mutableState.value = BackupUiState.Working
        viewModelScope.launch {
            mutableState.value = try {
                block()
            } catch (e: IOException) {
                android.util.Log.w(TAG, "backup/restore I/O", e)
                BackupUiState.WriteFailed
            } catch (e: SecurityException) {
                android.util.Log.w(TAG, "document access", e)
                BackupUiState.WriteFailed
            }
        }
    }

    private companion object {
        const val TAG = "Backup"
    }
}
