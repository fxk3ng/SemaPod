/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.buildlogic

import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.ExtensionAware
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/**
 * Kotlin Multiplatform library (sema-core, ai-api, ai-fake).
 *
 * Targets: Android (AGP's com.android.kotlin.multiplatform.library) + plain JVM. The JVM target runs
 * commonTest on the host, quickly and without Android. commonMain must stay free of Android
 * imports so iOS targets can be added in S6 without moving code.
 */
class KmpLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project): Unit = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        pluginManager.apply("com.android.kotlin.multiplatform.library")
        pluginManager.apply("semapod.quality")

        extensions.configure<KotlinMultiplatformExtension> {
            (this as ExtensionAware).extensions.configure<KotlinMultiplatformAndroidLibraryTarget> {
                namespace = semaNamespace()
                compileSdk {
                    version = release(libs.intVersion("compileSdk")) { minorApiLevel = libs.intVersion("compileSdkMinor") }
                }
                minSdk = libs.intVersion("minSdk")
                compilerOptions.jvmTarget.set(KOTLIN_JVM_TARGET)
            }
            jvm {
                compilerOptions.jvmTarget.set(KOTLIN_JVM_TARGET)
            }
            // Coroutines/Flow are part of the ai-api contracts, so every KMP module gets them.
            sourceSets.getByName("commonMain").dependencies {
                implementation(libs.lib("kotlinx-coroutines-core"))
            }
            sourceSets.getByName("commonTest").dependencies {
                implementation(libs.lib("kotlin-test"))
                implementation(libs.lib("kotlinx-coroutines-test"))
            }
        }

        // Make `./gradlew test` (the documented command) cover KMP host tests too.
        tasks.register("test") {
            group = "verification"
            description = "Runs the host (JVM) tests of this multiplatform module."
            dependsOn("jvmTest")
        }
    }
}
