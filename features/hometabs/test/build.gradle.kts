/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.hometabs.test"
}

dependencies {
    api(projects.features.hometabs.api)
    implementation(libs.coroutines.core)
    implementation(projects.libraries.designsystem)
    implementation(projects.tests.testutils)
}
