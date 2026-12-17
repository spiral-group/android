/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.features.aiconsent.api"
}

dependencies {
    implementation(projects.libraries.architecture)
    implementation(libs.coroutines.core)
}
