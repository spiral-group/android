/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.spiralpost.api"
}

dependencies {
    api(projects.libraries.matrix.api)
    api(projects.libraries.spiralrules)
    implementation(libs.coroutines.core)
}
