/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooGenericExceptionCaught") // A probe must record every failure, whatever its type.

package app.semapod.aibench.probe

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerationConfig
import com.google.mlkit.genai.prompt.ModelConfig
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** AICore / Gemini Nano and ML Kit GenAI speech availability. Never triggers a download. */
object MlKitProbe {
    /** PLAN.md launch QA languages (DEFAULT – confirm). */
    val QA_LOCALES: List<Locale> = listOf(
        "de-DE",
        "en-US",
        "es-ES",
        "fr-FR",
        "pt-BR",
        "it-IT",
        "nl-NL",
        "ja-JP",
    ).map(Locale::forLanguageTag)

    private const val TIMEOUT_MS = 15_000L

    fun featureStatusName(status: Int): String = when (status) {
        FeatureStatus.AVAILABLE -> "AVAILABLE"
        FeatureStatus.DOWNLOADABLE -> "DOWNLOADABLE"
        FeatureStatus.DOWNLOADING -> "DOWNLOADING"
        FeatureStatus.UNAVAILABLE -> "UNAVAILABLE"
        else -> "UNKNOWN($status)"
    }

    fun promptConfig(releaseStage: Int, preference: Int): GenerationConfig = GenerationConfig.Builder().apply {
        modelConfig = ModelConfig.Builder().apply {
            this.releaseStage = releaseStage
            this.preference = preference
        }.build()
    }.build()

    suspend fun probePrompt(): JSONArray {
        val out = JSONArray()
        val variants = listOf(
            "STABLE/FULL" to promptConfig(ModelReleaseStage.STABLE, ModelPreference.FULL),
            "STABLE/FAST" to promptConfig(ModelReleaseStage.STABLE, ModelPreference.FAST),
            "PREVIEW/FULL" to promptConfig(ModelReleaseStage.PREVIEW, ModelPreference.FULL),
        )
        for ((name, config) in variants) {
            val row = JSONObject().put("variant", name)
            try {
                val model = Generation.getClient(config)
                try {
                    val status = withTimeout(TIMEOUT_MS) { model.checkStatus() }
                    row.put("status", featureStatusName(status))
                    if (status == FeatureStatus.AVAILABLE) {
                        row.put("baseModelName", withTimeout(TIMEOUT_MS) { model.getBaseModelName() })
                        row.put("tokenLimit", withTimeout(TIMEOUT_MS) { model.getTokenLimit() })
                        val features = withTimeout(TIMEOUT_MS) { model.getAvailableFeatures() }.toSet()
                        row.put("systemPrompt", Feature.SYSTEM_PROMPT in features)
                        row.put("structuredOutput", Feature.STRUCTURED_OUTPUT in features)
                        row.put("caching", Feature.PREFIX_CACHING in features)
                        row.put("thinking", Feature.THINKING_MODE in features)
                    }
                } finally {
                    model.close()
                }
            } catch (e: Exception) {
                row.put("error", describe(e))
            }
            out.put(row)
        }
        return out
    }

    suspend fun probeSpeech(): JSONArray {
        val out = JSONArray()
        for (locale in QA_LOCALES) {
            val row = JSONObject().put("locale", locale.toLanguageTag())
            for ((modeName, mode) in listOf(
                "basic" to SpeechRecognizerOptions.Mode.MODE_BASIC,
                "advanced" to SpeechRecognizerOptions.Mode.MODE_ADVANCED,
            )) {
                row.put(modeName, speechStatus(locale, mode))
            }
            out.put(row)
        }
        return out
    }

    suspend fun speechStatus(locale: Locale, mode: Int): String = try {
        val options = SpeechRecognizerOptions.Builder().apply {
            this.locale = locale
            preferredMode = mode
        }.build()
        val client = SpeechRecognition.getClient(options)
        try {
            featureStatusName(withTimeout(TIMEOUT_MS) { client.checkStatus() })
        } finally {
            client.close()
        }
    } catch (e: Exception) {
        "ERROR: ${describe(e)}"
    }

    fun describe(e: Throwable): String = "${e.javaClass.simpleName}: ${e.message}"
}
