/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    `kotlin-dsl`
}

dependencies {
    // implementation (not compileOnly): every plugin then lives in one classloader,
    // and the KGP version here overrides the one AGP's built-in Kotlin would pick.
    implementation(libs.android.gradlePlugin)
    implementation(libs.kotlin.gradlePlugin)
    implementation(libs.compose.gradlePlugin)
    implementation(libs.serialization.gradlePlugin)
    implementation(libs.ksp.gradlePlugin)
    implementation(libs.hilt.gradlePlugin)
    implementation(libs.room.gradlePlugin)
    implementation(libs.detekt.gradlePlugin)
    implementation(libs.ktlint.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("root") {
            id = "semapod.root"
            implementationClass = "app.semapod.buildlogic.RootConventionPlugin"
        }
        register("androidApplication") {
            id = "semapod.android.application"
            implementationClass = "app.semapod.buildlogic.AndroidApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = "semapod.android.library"
            implementationClass = "app.semapod.buildlogic.AndroidLibraryConventionPlugin"
        }
        register("androidCompose") {
            id = "semapod.android.compose"
            implementationClass = "app.semapod.buildlogic.AndroidComposeConventionPlugin"
        }
        register("kmpLibrary") {
            id = "semapod.kmp.library"
            implementationClass = "app.semapod.buildlogic.KmpLibraryConventionPlugin"
        }
        register("hilt") {
            id = "semapod.hilt"
            implementationClass = "app.semapod.buildlogic.HiltConventionPlugin"
        }
        register("room") {
            id = "semapod.room"
            implementationClass = "app.semapod.buildlogic.RoomConventionPlugin"
        }
        register("serialization") {
            id = "semapod.serialization"
            implementationClass = "app.semapod.buildlogic.SerializationConventionPlugin"
        }
        register("quality") {
            id = "semapod.quality"
            implementationClass = "app.semapod.buildlogic.QualityConventionPlugin"
        }
    }
}
