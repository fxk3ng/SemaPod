/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("semapod.android.library")
    id("semapod.android.compose")
}

android {
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(projects.semaCore)
    // S5-21: MP3 clips from any episode (LAME).
    implementation(projects.semaMp3)
    // S4-02/03: a clip with the player's sound.
    api(projects.semaDsp)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    // The folder picker for saving clips (S5-14c).
    implementation(libs.androidx.activity.compose)
    // Preview of the cut (S5-14): its own player, so the listener's place in the episode stays where it is.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.common)

    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
