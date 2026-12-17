/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import android.os.Build
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.EnhancerStream
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.SpeechEnhancer
import app.semapod.ai.api.Support

/**
 * DeepFilterNet3 (S3-06a, ADR-020): libDF v0.5.6 on tract, MIT/Apache-2.0, through `libsema_dfn.so`
 * (`native/sema-dfn`, built for arm64-v8a only; elsewhere the provider says NOT_SUPPORTED). The model runs at
 * 48 kHz in 10 ms frames; other rates are resampled inside the stream. Latency ≈ 30 ms model + resampling + one
 * block of buffering. On a Pixel 10 Pro little core a stream costs about 37 % of the core (S3-06s).
 */
class DfnSpeechEnhancer : SpeechEnhancer {
    override val id = "deepfilternet3-cpu"
    override val tier = ProviderTier.BUNDLED_CPU

    override suspend fun supports(lang: LanguageTag?) = if (loaded) Support.FULL else Support.NONE

    override fun open(sampleRate: Int, attenuationLimitDb: Float): EnhancerStream {
        if (!loaded) throw AiUnavailableException(AiUnavailableException.Reason.NOT_SUPPORTED, "$id: no arm64 library")
        val handle = DfnNative.create(sampleRate, attenuationLimitDb)
        return Stream(handle, DfnNative.latency(handle))
    }

    private class Stream(private var handle: Long, override val latencyFrames: Int) : EnhancerStream {
        override fun process(input: FloatArray, output: FloatArray, n: Int) {
            check(handle != 0L) { "closed" }
            DfnNative.process(handle, input, output, n)
        }

        override fun reset() {
            check(handle != 0L) { "closed" }
            DfnNative.reset(handle)
        }

        override fun close() {
            if (handle != 0L) DfnNative.destroy(handle)
            handle = 0L
        }
    }

    private companion object {
        val loaded: Boolean by lazy {
            "arm64-v8a" in Build.SUPPORTED_ABIS && runCatching { System.loadLibrary("sema_dfn") }.isSuccess
        }
    }
}

/** JNI entry points of `libsema_dfn.so` (`native/sema-dfn/src/jni_api.rs`). Errors arrive as RuntimeException. */
internal object DfnNative {
    @JvmStatic external fun create(sampleRate: Int, attenLimDb: Float): Long

    @JvmStatic external fun latency(handle: Long): Int

    @JvmStatic external fun process(handle: Long, input: FloatArray, output: FloatArray, n: Int)

    @JvmStatic external fun reset(handle: Long)

    @JvmStatic external fun destroy(handle: Long)
}
