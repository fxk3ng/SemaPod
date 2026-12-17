/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

import app.semapod.buildlogic.PlaceFileTask

plugins {
    id("semapod.android.library")
}

// S5-21: MP3 encoding with LAME (LGPL-2.0-or-later, approved by Felix 2026-12-10), built from source as its own
// libmp3lame.so; see src/main/cpp/lame/README.semapod and docs/THIRD_PARTY.md.
android {
    ndkVersion = libs.versions.ndk.get()
    externalNativeBuild {
        ndkBuild {
            path = file("src/main/cpp/Android.mk")
        }
    }
}

// S5-30: the LAME source as built (the kept library files, config.h, Android.mk, the notice) ships inside the APK,
// so the binary is accompanied by its source (LGPL-2.0 §6(a)) and no written offer is needed (ADR-022).
val lameSource = tasks.register<Zip>("zipLameSource") {
    archiveFileName.set("LAME-3.100-source.zip") // the app reads it under this name (AboutSection.LAME_SOURCE)
    destinationDirectory.set(layout.buildDirectory.dir("generated/lameSource"))
    from("src/main/cpp") { include("lame/**", "config/**", "Android.mk") }
    from("src/main/assets/licenses") { include("LAME-*.txt") }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// The assets take it from a task of ours: a Zip's folder is no declared output, so as a generated source directory it
// would never be built (S5-37: the zip was missing from clean builds).
val lameSourceAsset = tasks.register<PlaceFileTask>("placeLameSource") {
    file.set(lameSource.flatMap { it.archiveFile })
    target.set("LAME-3.100-source.zip")
    outputDir.set(layout.buildDirectory.dir("generated/lameSourceAsset"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(lameSourceAsset) { it.outputDir }
    }
}

dependencies {
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
