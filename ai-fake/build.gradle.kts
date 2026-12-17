/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("semapod.kmp.library")
    id("semapod.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.aiApi)
        }
    }
}
