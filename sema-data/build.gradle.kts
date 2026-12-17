/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("semapod.android.library")
    id("semapod.room")
}

android {
    // Robolectric runs the DAO tests on the JVM against the platform SQLite.
    testOptions.unitTests.isIncludeAndroidResources = true
    // MigrationTestHelper reads the exported schemas as test assets.
    sourceSets.getByName("test").assets.directories.add("$projectDir/schemas")
}

dependencies {
    api(projects.semaCore)
    api(libs.androidx.room.runtime)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(projects.aiFake)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.kotlinx.coroutines.test)
}
