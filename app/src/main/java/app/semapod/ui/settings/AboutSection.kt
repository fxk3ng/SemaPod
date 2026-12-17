/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.semapod.BuildConfig
import app.semapod.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * About (S5-21): the version, and the licences that have to travel with the app. LAME is LGPL: its notice, where
 * its unmodified source is, and the licence text, read from the assets `sema-mp3` ships. S5-30: its source as built
 * ships too, and can be saved from here ([LAME_SOURCE]).
 */
@Composable
fun AboutSection(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Column(modifier) {
        ListItem(
            content = { Text(stringResource(R.string.about_version)) },
            supportingContent = {
                Text(BuildConfig.VERSION_NAME + "\n" + stringResource(R.string.about_own_license))
            },
        )
        ProjectLinks()
        SectionHeader(stringResource(R.string.about_licenses))
        LICENSES.forEach { (title, asset) ->
            ListItem(
                content = { Text(title) },
                supportingContent = { Text(stringResource(R.string.about_license_tap)) },
                modifier = Modifier.clickable { open = if (open == asset) null else asset },
            )
            if (open == asset) AssetText(asset)
        }
        SaveAsset(
            LITERT_NOTICE,
            stringResource(R.string.about_litert_notice),
            stringResource(R.string.about_litert_notice_save),
        )
        SaveAsset(
            LAME_SOURCE,
            stringResource(R.string.about_lame_source),
            stringResource(R.string.about_lame_source_save),
        )
    }
}

/** Saves [asset] where the listener picks (the system's file picker); nothing is sent anywhere. */
@Composable
private fun SaveAsset(asset: String, title: String, summary: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = stringResource(R.string.about_lame_source_saved)
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            context.assets.open(asset).use { it.copyTo(out) }
                        } != null
                    }.getOrDefault(false)
                }
                if (ok) Toast.makeText(context, saved, Toast.LENGTH_SHORT).show()
            }
        }
    }
    ListItem(
        content = { Text(title) },
        supportingContent = { Text(summary) },
        modifier = modifier.clickable { save.launch(asset) },
    )
}

@Composable
private fun AssetText(asset: String) {
    val context = LocalContext.current
    val text by produceState("", asset) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.assets.open(asset).bufferedReader().use { it.readText() } }.getOrDefault("")
        }
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** What has to be shown, with the asset that says it. */
internal val LICENSES = listOf(
    // S5-37: checked against what the build really contains (check<Variant>Notices).
    "Libraries and their licences" to "licenses/LIBRARIES.txt",
    "LAME 3.100 (MP3 encoder) — https://lame.sourceforge.io" to "licenses/LAME-NOTICE.txt",
    "GNU Lesser General Public License 2.0 (LAME)" to "licenses/LAME-LGPL-2.0.txt",
    // S3-03a: ai-android-bundled's assets.
    "Speaker recognition: sherpa-onnx, ONNX Runtime, pyannote, 3D-Speaker" to "licenses/SPEAKERS-NOTICE.txt",
    "Clean up speech: DeepFilterNet and its Rust crates" to "licenses/CLEAN-SPEECH-NOTICE.txt",
    "Apache License 2.0" to "licenses/APACHE-2.0.txt",
)

/** S5-37: the licences of what LiteRT's native library contains, from its AAR (`ai-android-bundled`). */
internal const val LITERT_NOTICE = "LiteRT-licences.zip"

/** S5-30: LAME's source as built, zipped by `sema-mp3`'s `zipLameSource` task into the assets. */
internal const val LAME_SOURCE = "LAME-3.100-source.zip"
