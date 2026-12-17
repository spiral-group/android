/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.features.spiralpost.test"
}

dependencies {
    api(projects.features.spiralpost.api)
    implementation(projects.libraries.matrix.test)
    implementation(libs.coroutines.core)
}
