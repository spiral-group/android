/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.agents.test"
}

dependencies {
    api(projects.features.agents.api)
    implementation(projects.libraries.architecture)
    implementation(libs.appyx.core)
}
