/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("semapod.android.library")
}

dependencies {
    api(libs.androidx.media3.common)
    // AnchoringAudioSink only (ForwardingAudioSink); whoever plays with it brings ExoPlayer.
    compileOnly(libs.androidx.media3.exoplayer)
    // S3-06a: speech enhancement streams (the SpeechEnhancer interface; the provider is bound by the app).
    api(project(":ai-api"))

    testImplementation(libs.junit)
    // The BS.1770 meter and the loudness plan (S3-05), to measure what the processor does.
    testImplementation(project(":sema-core"))
    testImplementation(project(":ai-fake"))
}
