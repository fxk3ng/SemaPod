/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("semapod.android.library")
}

dependencies {
    api(projects.aiApi)
    implementation(libs.kotlinx.coroutines.android)
    // ML Kit's Clearcut backend ships but is unregistered in the app manifest, so nothing is uploaded (ADR-016).
    implementation(libs.mlkit.genai.speech.recognition)
    implementation(libs.mlkit.genai.prompt)

    testImplementation(libs.junit)
}
