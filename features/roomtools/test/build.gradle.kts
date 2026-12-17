/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.roomtools.test"
}

dependencies {
    api(projects.features.roomtools.api)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.matrix.api)
    implementation(projects.tests.testutils)
    implementation(libs.appyx.core)
}
