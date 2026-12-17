/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.features.links.api"
}

dependencies {
    api(projects.libraries.spirallinks)
    implementation(libs.coroutines.core)
}
