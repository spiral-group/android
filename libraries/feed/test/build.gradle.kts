/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.feed.test"
}

dependencies {
    api(projects.libraries.feed.api)
    api(libs.serialization.json)
    implementation(libs.coroutines.core)
    implementation(libs.kotlinx.collections.immutable)
    api(projects.libraries.platformsync.test)
    implementation(projects.tests.testutils)
}
