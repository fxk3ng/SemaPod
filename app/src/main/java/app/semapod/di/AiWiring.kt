/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import android.content.Context
import app.semapod.ai.android.bundled.DfnSpeechEnhancer
import app.semapod.ai.android.bundled.SherpaDiarizer
import app.semapod.ai.android.bundled.YamnetTagger
import app.semapod.ai.android.os.MlKitPromptLlm
import app.semapod.ai.android.os.MlKitSpeechAsr
import app.semapod.ai.android.os.MlKitSystemModels
import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.SystemModels
import app.semapod.sema.core.chapters.LexicalEmbedder
import app.semapod.sema.core.search.LibrarySearch
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.search.RoomSearchIndex
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AiWiring {
    /**
     * The one router (rule 2: every AI task goes through it). OS providers first (ai-android-os): ML Kit speech for
     * ASR, Gemini Nano (ML Kit Prompt API) for LLM tasks; bundled YAMNet (ai-android-bundled) tags sound for the
     * acoustic ad pass. Tasks without a provider report
     * [app.semapod.ai.api.NoProviderException] and callers fall back (search: words only; SYNC: skipped until a
     * recognizer is usable; ADS: cue words only).
     */
    @Provides
    @Singleton
    fun router(@ApplicationContext context: Context): CapabilityRouter = DefaultCapabilityRouter(
        AiProviders(
            asr = listOf(MlKitSpeechAsr(context)),
            taggers = listOf(YamnetTagger(context)),
            // S3-03a (ADR-024): pyannote + CAM++ via sherpa-onnx, bundled; arm64 only. Used when the setting is on.
            diarizers = listOf(SherpaDiarizer(context)),
            // S3-06a (ADR-020): DeepFilterNet3 for "Clean up speech" on playback; arm64 only.
            enhancers = listOf(DfnSpeechEnhancer()),
            llm = listOf(MlKitPromptLlm()),
            // S2-12: lexical, pure Kotlin; chapters (TextTiling) and search work without a neural embedder.
            embedders = listOf(LexicalEmbedder()),
        ),
    )

    /** S4-10: what Settings shows and downloads. */
    @Provides
    @Singleton
    fun systemModels(@ApplicationContext context: Context): SystemModels = MlKitSystemModels(context)

    @Provides
    @Singleton
    fun librarySearch(db: SemaPodDatabase, router: CapabilityRouter): LibrarySearch =
        LibrarySearch(RoomSearchIndex(db), router)
}
