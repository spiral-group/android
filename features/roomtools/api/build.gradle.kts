/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-compose-library")
    id("kotlin-parcelize")
}

android {
    namespace = "io.element.android.features.roomtools.api"
}

dependencies {
    api(projects.libraries.architecture)
    api(projects.libraries.agents.api)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.uiStrings)
    implementation(libs.kotlinx.collections.immutable)
}
