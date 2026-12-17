/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.os

import android.content.Context
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ModelProgress
import app.semapod.ai.api.ModelState
import app.semapod.ai.api.SystemModels
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** [SystemModels] through ML Kit: its speech recogniser's languages, and Gemini Nano in AICore. */
class MlKitSystemModels(context: Context) : SystemModels {
    private val asr = MlKitSpeechAsr(context)

    override val speechLanguages = SpeechLocales.languages.map(LanguageTag::of)

    override suspend fun speech(lang: LanguageTag): ModelState =
        if (!asr.permitted()) ModelState.NEEDS_PERMISSION else asr.state(lang)

    @Suppress("SwallowedException") // the state is the answer
    override suspend fun text(): ModelState = try {
        val client = Generation.getClient()
        try {
            modelState(client.checkStatus())
        } finally {
            client.close()
        }
    } catch (e: GenAiException) {
        ModelState.UNAVAILABLE
    } catch (e: LinkageError) {
        ModelState.UNAVAILABLE
    }

    override fun fetchSpeech(lang: LanguageTag): Flow<ModelProgress> = flow {
        val client = asr.downloadClient(lang)
        if (client == null) {
            emit(ModelProgress.Failed("no recogniser for $lang"))
            return@flow
        }
        try {
            emitAll(client.download().progress())
        } finally {
            client.close()
        }
    }.catching()

    override fun fetchText(): Flow<ModelProgress> = flow {
        val client = Generation.getClient()
        try {
            emitAll(client.download().progress())
        } finally {
            client.close()
        }
    }.catching()

    private fun Flow<ModelProgress>.catching() = catch { e ->
        if (e !is GenAiException && e !is AiUnavailableException && e !is LinkageError) throw e
        emitAll(flowOf(ModelProgress.Failed(e.message ?: e.javaClass.simpleName)))
    }
}

internal fun modelState(status: Int): ModelState = when (status) {
    FeatureStatus.AVAILABLE -> ModelState.READY
    FeatureStatus.DOWNLOADABLE -> ModelState.DOWNLOADABLE
    FeatureStatus.DOWNLOADING -> ModelState.DOWNLOADING
    else -> ModelState.UNAVAILABLE
}

/** ML Kit tells the size once, at the start, then only what has arrived. */
internal fun Flow<DownloadStatus>.progress(): Flow<ModelProgress> {
    var total: Long? = null
    return map { s ->
        when (s) {
            is DownloadStatus.DownloadStarted -> {
                total = s.bytesToDownload.takeIf { it > 0 }
                ModelProgress.Running(0, total)
            }

            is DownloadStatus.DownloadProgress -> ModelProgress.Running(s.totalBytesDownloaded, total)

            is DownloadStatus.DownloadFailed -> ModelProgress.Failed(s.e.message ?: "download failed")

            else -> ModelProgress.Done
        }
    }
}
