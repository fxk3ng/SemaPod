/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.register

/** Root project: license-header check for root scripts and build-logic itself, and the repo-wide branding check. */
class RootConventionPlugin : Plugin<Project> {
    override fun apply(target: Project): Unit = with(target) {
        require(this == rootProject) { "semapod.root must only be applied to the root project" }
        val checkBranding = tasks.register<CheckBrandingTask>("checkBranding") {
            group = "verification"
            description = "Fails if another podcast app's name, package id or host appears outside docs/ (rule 5)."
            sources.from(fileTree(".") { exclude(BRANDING_IGNORED) })
            root.set(layout.projectDirectory)
            report.set(layout.buildDirectory.file("reports/branding/findings.txt"))
        }
        tasks.register<CheckLicenseHeadersTask>("checkLicenseHeaders") {
            group = "verification"
            description = "Checks license headers in root build scripts and build-logic."
            sources.from(
                fileTree(".") { include("*.gradle.kts") },
                fileTree("build-logic") {
                    include("*.gradle.kts", "src/**/*.kt", "src/**/*.kts")
                    exclude("build/**")
                },
            )
            allowMpl.convention(false)
            report.set(layout.buildDirectory.file("reports/license-headers/violations.txt"))
            // Part of the standard gate (CLAUDE.md "Full CI gate") without changing its command line.
            dependsOn(checkBranding)
        }
    }
}
