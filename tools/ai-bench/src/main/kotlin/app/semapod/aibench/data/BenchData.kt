/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class AsrClip(val id: String, val lang: String, val wav: File, val reference: File)

data class DiarClip(val id: String, val wav: File, val rttm: File, val maxSeconds: Double)

data class WhisperModel(val id: String, val encoder: File, val decoder: File, val tokens: File)

data class DiarModels(val segmentation: File, val embedding: File)

/** [backends]: LiteRT-LM backends this build targets (e.g. a Tensor-G5-compiled file); empty = any. */
data class LlmModel(val id: String, val file: File, val backends: Set<String> = emptySet())

enum class LlmTask { CHAPTER_TITLE, AD_CLASSIFY }

/** One LLM prompt case. [expected] is the gold label for AD_CLASSIFY ("ad"/"content"); null for free text. */
data class LlmCase(val id: String, val lang: String, val task: LlmTask, val input: String, val expected: String?)

/**
 * Everything a bench run reads. Produced on the host by tools/ai-bench/scripts/prepare_bench_data.py
 * and pushed with adb to /sdcard/Android/data/app.semapod.aibench/files/bench/
 * (manifest.json + audio/ + models/). Paths in the manifest are relative to that dir.
 */
data class BenchData(
    val root: File,
    val asrClips: List<AsrClip>,
    val diarClips: List<DiarClip>,
    val whisperModels: List<WhisperModel>,
    val diarModels: DiarModels?,
    val llmModels: List<LlmModel>,
    val llmCases: List<LlmCase>,
) {
    companion object {
        private const val DEFAULT_DIAR_SECONDS = 600.0

        fun load(root: File, llmCasesJson: String): BenchData {
            val m = JSONObject(File(root, "manifest.json").readText())
            fun f(path: String) = File(root, path)
            val asr = m.optJSONArray("asrClips").objects().map {
                AsrClip(it.getString("id"), it.getString("lang"), f(it.getString("wav")), f(it.getString("reference")))
            }
            return BenchData(
                root = root,
                asrClips = asr,
                diarClips = m.optJSONArray("diarClips").objects().map {
                    DiarClip(
                        it.getString("id"),
                        f(it.getString("wav")),
                        f(it.getString("rttm")),
                        it.optDouble("maxSeconds", DEFAULT_DIAR_SECONDS),
                    )
                },
                whisperModels = m.optJSONArray("whisperModels").objects().map {
                    val dir = f(it.getString("dir"))
                    val p = it.getString("prefix")
                    WhisperModel(
                        it.getString("id"),
                        File(dir, "$p-encoder.int8.onnx"),
                        File(dir, "$p-decoder.int8.onnx"),
                        File(dir, "$p-tokens.txt"),
                    )
                },
                diarModels = m.optJSONObject("diarization")?.let {
                    DiarModels(f(it.getString("segmentation")), f(it.getString("embedding")))
                },
                llmModels = m.optJSONArray("llmModels").objects().map {
                    LlmModel(
                        it.getString("id"),
                        f(it.getString("file")),
                        it.optJSONArray("backends")?.let { a ->
                            (0 until a.length()).map { i -> a.getString(i) }.toSet()
                        }
                            ?: emptySet(),
                    )
                },
                llmCases = parseLlmCases(llmCasesJson) + chapterCasesFrom(asr),
            )
        }

        fun parseLlmCases(json: String): List<LlmCase> = JSONArray(json).objects().map {
            LlmCase(
                it.getString("id"),
                it.getString("lang"),
                LlmTask.valueOf(it.getString("task")),
                it.getString("input"),
                it.optString("expected").ifEmpty {
                    null
                },
            )
        }

        /** Chapter-title cases from the first ~1,500 characters of each ASR reference transcript. */
        private const val CHAPTER_INPUT_CHARS = 1500

        fun chapterCasesFrom(clips: List<AsrClip>): List<LlmCase> = clips.filter { it.reference.isFile }.map {
            LlmCase(
                "chapter-${it.id}",
                it.lang,
                LlmTask.CHAPTER_TITLE,
                it.reference.readText().take(CHAPTER_INPUT_CHARS),
                null,
            )
        }

        private fun JSONArray?.objects(): List<JSONObject> = if (this ==
            null
        ) {
            emptyList()
        } else {
            (0 until length()).map { getJSONObject(it) }
        }
    }
}
