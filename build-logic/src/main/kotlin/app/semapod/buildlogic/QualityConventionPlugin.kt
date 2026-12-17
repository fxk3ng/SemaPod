/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.buildlogic

import dev.detekt.gradle.extensions.DetektExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.register
import org.jlleitschuh.gradle.ktlint.KtlintExtension

/** detekt + ktlint + license-header check for every module. Applied by the module-type plugins. */
class QualityConventionPlugin : Plugin<Project> {
    override fun apply(target: Project): Unit = with(target) {
        pluginManager.apply("dev.detekt")
        pluginManager.apply("org.jlleitschuh.gradle.ktlint")

        extensions.configure<DetektExtension> {
            buildUponDefaultConfig.set(true)
            parallel.set(true)
            config.setFrom(rootProject.file("config/detekt/detekt.yml"))
            source.setFrom(
                SOURCE_SET_DIRS.map { "src/$it/kotlin" } + SOURCE_SET_DIRS.map { "src/$it/java" },
            )
        }

        extensions.configure<KtlintExtension> {
            version.set(libs.findVersion("ktlint").get().requiredVersion)
            android.set(true)
            filter {
                exclude { it.file.path.contains("/build/") }
            }
        }
        dependencies {
            add("ktlintRuleset", libs.lib("compose-rules-ktlint"))
        }

        val checkHeaders = tasks.register<CheckLicenseHeadersTask>("checkLicenseHeaders") {
            group = "verification"
            description = "Checks that every Kotlin source and build script carries the SemaPod license header."
            sources.from(
                fileTree("src") { include("**/*.kt", "**/*.kts") },
                fileTree(".") { include("*.gradle.kts") },
            )
            allowMpl.convention(false)
            report.set(layout.buildDirectory.file("reports/license-headers/violations.txt"))
        }
        tasks.matching { it.name == "check" }.configureEach { dependsOn(checkHeaders) }
    }

    private companion object {
        val SOURCE_SET_DIRS = listOf(
            "main", "test", "androidTest", "debug",
            "commonMain", "commonTest", "jvmMain", "jvmTest", "androidMain",
        )
    }
}
