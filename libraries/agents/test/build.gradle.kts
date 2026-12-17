/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.agents.test"
}

dependencies {
    api(projects.libraries.agents.api)
    implementation(libs.coroutines.core)
    implementation(libs.kotlinx.collections.immutable)
    implementation(projects.libraries.matrix.api)
    api(projects.libraries.platformsync.test)
    implementation(projects.tests.testutils)
}
