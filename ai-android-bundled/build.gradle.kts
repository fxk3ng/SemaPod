/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

import app.semapod.buildlogic.ExtractTask
import app.semapod.buildlogic.PlaceFileTask
import app.semapod.buildlogic.VerifiedDownloadTask

plugins {
    id("semapod.android.library")
}

android {
    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

// S3-03a (ADR-024): speaker diarization with sherpa-onnx, bundled. The AAR is published only as a GitHub release
// asset (pinned by SHA-256, as in tools/ai-bench); a library can't depend on a local AAR, so its classes and the
// arm64 libraries the JNI layer needs are taken out of it. The models are pinned the same way and become assets.
val sherpaOnnxVersion: String = libs.versions.sherpaOnnx.get()
val sherpaReleases = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
val thirdParty = layout.buildDirectory.dir("third-party")

val fetchSherpaOnnxAar = tasks.register<VerifiedDownloadTask>("fetchSherpaOnnxAar") {
    url.set("$sherpaReleases/v$sherpaOnnxVersion/sherpa-onnx-$sherpaOnnxVersion.aar")
    sha256.set("4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50")
    outputFile.set(thirdParty.map { it.file("sherpa-onnx-$sherpaOnnxVersion.aar") })
}
val sherpaClasses = tasks.register<ExtractTask>("extractSherpaOnnxClasses") {
    archive.set(fetchSherpaOnnxAar.flatMap { it.outputFile })
    entries.put("classes.jar", "sherpa-onnx.jar")
    outputDir.set(thirdParty.map { it.dir("sherpa-onnx-classes") })
}
val sherpaJni = tasks.register<ExtractTask>("extractSherpaOnnxJni") {
    archive.set(fetchSherpaOnnxAar.flatMap { it.outputFile })
    // libsherpa-onnx-jni.so needs only libonnxruntime.so (readelf NEEDED); the C and C++ API libraries stay out.
    listOf("libsherpa-onnx-jni.so", "libonnxruntime.so").forEach { entries.put("jni/arm64-v8a/$it", "arm64-v8a/$it") }
    outputDir.set(thirdParty.map { it.dir("sherpa-onnx-jni") })
}

val fetchSegmentation = tasks.register<VerifiedDownloadTask>("fetchDiarizationSegmentation") {
    url.set("$sherpaReleases/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2")
    sha256.set("24615ee884c897d9d2ba09bb4d30da6bb1b15e685065962db5b02e76e4996488")
    outputFile.set(thirdParty.map { it.file("pyannote-segmentation-3-0.tar.bz2") })
}
val segmentation = tasks.register<ExtractTask>("extractDiarizationSegmentation") {
    archive.set(fetchSegmentation.flatMap { it.outputFile })
    val from = "sherpa-onnx-pyannote-segmentation-3-0"
    entries.put("$from/model.onnx", "models/diarization/segmentation.onnx") // fp32: the model ADR-002 measured
    entries.put("$from/LICENSE", "models/diarization/segmentation-LICENSE.txt")
    outputDir.set(layout.buildDirectory.dir("generated/diarization/segmentation"))
}
val fetchEmbedding = tasks.register<VerifiedDownloadTask>("fetchDiarizationEmbedding") {
    url.set("$sherpaReleases/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx")
    sha256.set("98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5")
    outputFile.set(thirdParty.map { it.file("campplus_sv_en_voxceleb_16k.onnx") })
}
val embedding = tasks.register<PlaceFileTask>("placeDiarizationEmbedding") {
    file.set(fetchEmbedding.flatMap { it.outputFile })
    target.set("models/diarization/embedding.onnx")
    outputDir.set(layout.buildDirectory.dir("generated/diarization/embedding"))
}

// S5-37: LiteRT's AAR holds the licences of everything in its native library (2 MB of text). They ship zipped, and
// Settings → About saves them.
val litertAar = configurations.detachedConfiguration(
    dependencies.create("com.google.ai.edge.litert:litert:${libs.versions.litert.get()}@aar"),
)
val litertNotice = tasks.register<Zip>("zipLitertNotice") {
    archiveFileName.set("LiteRT-licences.zip") // the app reads it under this name (AboutSection.LITERT_NOTICE)
    destinationDirectory.set(layout.buildDirectory.dir("generated/litertNotice"))
    from(provider { zipTree(litertAar.singleFile) }) { include("LICENSE", "THIRD_PARTY_NOTICE.txt") }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// The assets take it from a task of ours: a Zip's folder is no declared output, so as a generated source directory it
// would never be built (see sema-mp3).
val litertNoticeAsset = tasks.register<PlaceFileTask>("placeLitertNotice") {
    file.set(litertNotice.flatMap { it.archiveFile })
    target.set("LiteRT-licences.zip")
    outputDir.set(layout.buildDirectory.dir("generated/litertNoticeAsset"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(litertNoticeAsset) { it.outputDir }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(sherpaJni) { it.outputDir }
        variant.sources.assets?.addGeneratedSourceDirectory(segmentation) { it.outputDir }
        variant.sources.assets?.addGeneratedSourceDirectory(embedding) { it.outputDir }
    }
}

dependencies {
    api(projects.aiApi)
    implementation(files(sherpaClasses.flatMap { it.outputDir.file("sherpa-onnx.jar") }))
    implementation(libs.litert)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
