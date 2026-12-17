/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.player.feed.opml.OpmlParser
import app.semapod.player.library.LibraryRepository
import app.semapod.player.library.RefreshInterval
import app.semapod.player.library.RefreshPreferences
import app.semapod.player.library.RefreshScheduler
import app.semapod.player.library.RefreshSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject

sealed interface SettingsMessage {
    data class Imported(val added: Int, val alreadySubscribed: Int) : SettingsMessage

    data class ImportFailed(val reason: String) : SettingsMessage

    data class Exported(val count: Int) : SettingsMessage

    data class ExportFailed(val reason: String) : SettingsMessage

    data object RefreshQueued : SettingsMessage
}

/**
 * OPML import/export through the Storage Access Framework (PLAN S1-04: in Settings, no accounts). Files are read
 * and written only where the user points the system picker; nothing is uploaded.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: LibraryRepository,
    private val settings: RefreshSettings,
    private val scheduler: RefreshScheduler,
) : ViewModel() {
    val preferences: StateFlow<RefreshPreferences> = settings.preferences

    private val messageChannel = Channel<SettingsMessage>(Channel.BUFFERED)
    val messages: Flow<SettingsMessage> = messageChannel.receiveAsFlow()

    fun setInterval(interval: RefreshInterval) {
        settings.update { it.copy(interval = interval) }
        scheduler.applySchedule()
    }

    fun setUnmeteredOnly(enabled: Boolean) {
        settings.update { it.copy(unmeteredOnly = enabled) }
        scheduler.applySchedule()
    }

    fun refreshNow() {
        scheduler.refreshNow()
        viewModelScope.launch { messageChannel.send(SettingsMessage.RefreshQueued) }
    }

    fun importOpml(uri: Uri) {
        viewModelScope.launch {
            val message = try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readCapped(MAX_OPML_BYTES) }
                        ?: throw IOException("no data")
                }
                val summary = repository.importOpml(bytes)
                if (summary.addedIds.isEmpty() && summary.alreadySubscribed == 0) {
                    SettingsMessage.ImportFailed(summary.warnings.firstOrNull() ?: "no podcasts found")
                } else {
                    if (summary.addedIds.isNotEmpty()) scheduler.refreshNow(summary.addedIds)
                    SettingsMessage.Imported(summary.addedIds.size, summary.alreadySubscribed)
                }
            } catch (e: IOException) {
                SettingsMessage.ImportFailed(e.message ?: "I/O error")
            } catch (e: SecurityException) {
                SettingsMessage.ImportFailed(e.message ?: "permission denied")
            }
            messageChannel.send(message)
        }
    }

    fun exportOpml(uri: Uri) {
        viewModelScope.launch {
            val message = try {
                val xml = repository.exportOpml()
                withContext(Dispatchers.IO) {
                    // "wt": truncate, in case the user picked an existing, longer file.
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(xml.encodeToByteArray()) }
                        ?: throw IOException("can't open the file")
                }
                SettingsMessage.Exported(OpmlParser.parse(xml).feeds.size)
            } catch (e: IOException) {
                SettingsMessage.ExportFailed(e.message ?: "I/O error")
            } catch (e: SecurityException) {
                SettingsMessage.ExportFailed(e.message ?: "permission denied")
            }
            messageChannel.send(message)
        }
    }

    private fun InputStream.readCapped(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(BUFFER_BYTES)
        while (true) {
            val n = read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > limit) throw IOException("file larger than ${limit / MIB} MiB")
        }
        return out.toByteArray()
    }

    private companion object {
        const val MIB = 1 shl 20
        const val MAX_OPML_BYTES = 10 * MIB
        const val BUFFER_BYTES = 64 * 1024
    }
}
