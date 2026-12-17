/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.engines

import app.semapod.aibench.data.LlmModel
import app.semapod.aibench.probe.MlKitProbe
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.time.Duration.Companion.minutes

data class LlmOutput(
    val text: String,
    val latencyS: Double,
    val timeToFirstTokenS: Double?,
    val promptTokens: Int?,
    val prefillTokensPerS: Double?,
    val decodeTokensPerS: Double?,
    val decodeTokens: Int? = null,
    /** Text the engine routed to side channels (e.g. Qwen3 "thinking"), by channel name: char counts only. */
    val channelChars: Map<String, Int> = emptyMap(),
)

interface BenchLlm : AutoCloseable {
    val id: String

    /** Returns a short description of the loaded model (name/version) for the report. */
    suspend fun load(): String

    /** Input token limit if the engine exposes one. */
    suspend fun maxInputTokens(): Int? = null

    suspend fun generate(prompt: String, maxOutputTokens: Int): LlmOutput

    override fun close() {}
}

private const val NANOS = 1e9
private val DOWNLOAD_TIMEOUT = 10.minutes

/** Gemini Nano through ML Kit GenAI Prompt API (AICore). Streams to measure time to first token. */
class GeminiNanoLlm(private val allowDownload: Boolean) : BenchLlm {
    override val id = "gemini-nano-mlkit"
    private var model: GenerativeModel? = null

    override suspend fun load(): String {
        val m = Generation.getClient(MlKitProbe.promptConfig(ModelReleaseStage.STABLE, ModelPreference.FULL))
        var status = m.checkStatus()
        if (status == FeatureStatus.DOWNLOADABLE && allowDownload) {
            // AICore fetches the model (system-managed, shared). Allowed by CLAUDE.md rule 1 ("model downloads").
            // AICore may defer the download (Wi-Fi/charging); don't let that stall an unattended run.
            withTimeoutOrNull(DOWNLOAD_TIMEOUT) { m.download().collect { } }
            status = m.checkStatus()
        }
        if (status != FeatureStatus.AVAILABLE) {
            m.close()
            throw EngineUnavailable("Gemini Nano status ${MlKitProbe.featureStatusName(status)}")
        }
        m.warmup()
        model = m
        return m.getBaseModelName()
    }

    override suspend fun maxInputTokens(): Int? = model?.getTokenLimit()

    override suspend fun generate(prompt: String, maxOutputTokens: Int): LlmOutput {
        val m = checkNotNull(model) { "load() first" }
        val request = generateContentRequest(TextPart(prompt)) {
            temperature = TEMPERATURE
            topK = 1
            this.maxOutputTokens = maxOutputTokens
        }
        val promptTokens = m.countTokens(request).totalTokens
        val t0 = System.nanoTime()
        var ttft: Double? = null
        val sb = StringBuilder()
        m.generateContentStream(request).collect { chunk ->
            if (ttft == null) ttft = (System.nanoTime() - t0) / NANOS
            sb.append(chunk.candidates.firstOrNull()?.text.orEmpty())
        }
        return LlmOutput(sb.toString(), (System.nanoTime() - t0) / NANOS, ttft, promptTokens, null, null)
    }

    override fun close() {
        model?.close()
        model = null
    }

    private companion object {
        const val TEMPERATURE = 0.2f
    }
}

/** A bundled .litertlm model (Gemma/Qwen class) via LiteRT-LM on the given backend. */
class LiteRtLmLlm(
    private val model: LlmModel,
    private val backendName: String,
    private val nativeLibDir: String,
    private val cacheDir: File,
) : BenchLlm {
    override val id = "litertlm-${model.id}-${backendName.lowercase()}"
    private var engine: Engine? = null

    /**
     * SmolLM3 ignores ThinkingConfig and spent the whole 64-token budget in its "thought" channel (2026-12-05,
     * 0/18). Its chat template switches reasoning off when the system prompt contains "/no_think".
     */
    private val systemInstruction: Contents? = if (model.id.startsWith("smollm3")) Contents.of("/no_think") else null

    private fun backend(): Backend = when (backendName) {
        "CPU" -> Backend.CPU()
        "GPU" -> Backend.GPU()
        "NPU" -> Backend.NPU(nativeLibDir)
        "GOOGLE_TENSOR" -> Backend.GOOGLE_TENSOR()
        else -> throw IllegalArgumentException("unknown backend $backendName")
    }

    // enableBenchmark must be set before the engine exists, or getBenchmarkInfo() stays empty.
    @OptIn(ExperimentalApi::class)
    override suspend fun load(): String {
        if (!model.file.isFile) throw EngineUnavailable("missing ${model.file}")
        ExperimentalFlags.enableBenchmark = true
        val e = Engine(EngineConfig(modelPath = model.file.path, backend = backend(), cacheDir = cacheDir.path))
        try {
            e.initialize()
        } catch (
            // LiteRT-LM throws plain exceptions on unsupported backends.
            @Suppress("TooGenericExceptionCaught") t: Exception,
        ) {
            // close() on a never-initialised engine throws "Engine is not initialized.", which used to replace
            // the real cause in every report row (2026-12-05). Keep the init error; the close error is noise.
            runCatching { e.close() }
            throw EngineUnavailable("$backendName init failed: ${t.javaClass.simpleName}: ${t.message}", t)
        }
        engine = e
        return model.file.name
    }

    @OptIn(ExperimentalApi::class) // getBenchmarkInfo(): prefill/decode throughput, exactly what the bench needs
    override suspend fun generate(prompt: String, maxOutputTokens: Int): LlmOutput {
        val e = checkNotNull(engine) { "load() first" }
        val conversation = e.createConversation(
            ConversationConfig(
                systemInstruction = systemInstruction,
                samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0, seed = 0),
                maxOutputToken = maxOutputTokens,
                // Short JSON tasks: thinking (Qwen3 default) burns the output budget before any answer token.
                thinkingConfig = ThinkingConfig(enableThinking = false),
            ),
        )
        try {
            val t0 = System.nanoTime()
            val reply = conversation.sendMessage(prompt)
            val latency = (System.nanoTime() - t0) / NANOS
            val text = reply.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
            val info = runCatching { conversation.getBenchmarkInfo() }.getOrNull()
            return LlmOutput(
                text = text,
                latencyS = latency,
                timeToFirstTokenS = info?.timeToFirstTokenInSecond,
                promptTokens = info?.lastPrefillTokenCount,
                prefillTokensPerS = info?.lastPrefillTokensPerSecond,
                decodeTokensPerS = info?.lastDecodeTokensPerSecond,
                decodeTokens = info?.lastDecodeTokenCount,
                channelChars = reply.channels.mapValues { it.value.length },
            )
        } finally {
            conversation.close()
        }
    }

    override fun close() {
        engine?.close()
        engine = null
    }
}

/** Deterministic fake: answers the JSON schema each task asks for. */
class FakeLlm : BenchLlm {
    override val id = "fake-llm"

    override suspend fun load() = "fake"

    override suspend fun maxInputTokens() = FAKE_LIMIT

    override suspend fun generate(prompt: String, maxOutputTokens: Int): LlmOutput {
        val text = if (prompt.contains("\"label\"")) {
            val isAd = Regex(
                "(?i)promo|code|sponsor|rabatt|% off|discount|gutschein|" +
                    "descuento|réduction|sconto|korting|desconto|クーポン",
            )
                .containsMatchIn(Prompts.fencedInput(prompt))
            """{"label": "${if (isAd) "ad" else "content"}", "confidence": 0.9}"""
        } else {
            """{"title": "Fake chapter title"}"""
        }
        return LlmOutput(text, 0.0, 0.0, prompt.length / CHARS_PER_TOKEN, null, null)
    }

    private companion object {
        const val FAKE_LIMIT = 4000
        const val CHARS_PER_TOKEN = 4
    }
}
