/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.callstab.api"
}

dependencies {
    implementation(projects.features.hometabs.api)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.testtags)
    implementation(projects.libraries.uiStrings)
}
