import extension.testCommonDependencies

/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.libraries.agents.api"
}

dependencies {
    api(projects.libraries.matrix.api)
    api(projects.libraries.platformsync.api)
    implementation(projects.libraries.core)
    implementation(libs.coroutines.core)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.serialization.json)
    api(projects.libraries.spiralrules)

    testCommonDependencies(libs)
    testImplementation(projects.libraries.agents.test)
}
