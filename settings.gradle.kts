/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "SemaPod"

include(":app")

// Player (fresh build, ADR-001)
include(":player-feed")
include(":player-discovery")
include(":player-library")
include(":player-playback")
include(":player-download")
include(":player-backup")
include(":sema-analysis")

// AI abstraction + providers
include(":ai-api")
include(":ai-android-os")
include(":ai-android-bundled")
include(":ai-fake")

// Sema core
include(":sema-core")
include(":sema-data")
include(":sema-dsp")
include(":sema-mp3")

// Features
include(":feature-transcript")
include(":feature-clips")
include(":feature-speakers")
include(":feature-people")
include(":feature-dashboard")


// Developer tools (never shipped)
include(":tools:ai-bench")
