/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
    id("kotlin-parcelize")
}

android {
    namespace = "io.element.android.features.agents.api"
}

dependencies {
    api(projects.libraries.agents.api)
    api(projects.libraries.architecture)
    implementation(projects.libraries.matrix.api)
}
