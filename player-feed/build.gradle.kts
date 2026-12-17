/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("semapod.kmp.library")
}

// Real-world feed fixtures (git-ignored, see tools/feeds/fetch_feed_fixtures.py); RealFeedsTest skips without them.
val realFeeds: File = rootProject.file("testdata/feeds/real")
tasks.withType<Test>().configureEach {
    systemProperty("semapod.realFeeds", realFeeds.absolutePath)
    inputs.files(fileTree(realFeeds)).withPropertyName("realFeeds").withPathSensitivity(PathSensitivity.RELATIVE)
}
