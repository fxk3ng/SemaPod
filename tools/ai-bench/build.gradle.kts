/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

import app.semapod.buildlogic.VerifiedDownloadTask

plugins {
    id("semapod.android.application")
    id("semapod.android.compose")
}

android {
    namespace = "app.semapod.aibench"
    defaultConfig {
        applicationId = "app.semapod.aibench"
        versionCode = 1
        versionName = "0.1.0"
        // Phones (arm64) and the Apple-Silicon / CI emulators (arm64, x86_64). Keeps the APK manageable.
        ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
    }
    // LiteRT's NPU backend dlopen()s the vendor dispatch library from applicationInfo.nativeLibraryDir, so
    // native libs must be extracted on install rather than mapped from the APK.
    packaging { jniLibs { useLegacyPackaging = true } }
}

// sherpa-onnx is published only as a GitHub release asset, not to Maven. Pinned by SHA-256.
val sherpaOnnxVersion: String = libs.versions.sherpaOnnx.get()
val fetchSherpaOnnxAar = tasks.register<VerifiedDownloadTask>("fetchSherpaOnnxAar") {
    url.set(
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaOnnxVersion/sherpa-onnx-$sherpaOnnxVersion.aar",
    )
    sha256.set("4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50")
    outputFile.set(layout.buildDirectory.file("third-party/sherpa-onnx-$sherpaOnnxVersion.aar"))
}

dependencies {
    implementation(files(fetchSherpaOnnxAar.flatMap { it.outputFile }))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.mlkit.genai.speech.recognition)
    implementation(libs.litert)
    implementation(libs.litertlm.android)
    // Google Tensor NPU dispatch library + optional libedgetpu manifest entries. Without it LiteRT registers only
    // CPU/GPU accelerators and "NPU" silently runs elsewhere (2026-12-05 shootout).
    implementation(libs.litert.npu.google.tensor)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
