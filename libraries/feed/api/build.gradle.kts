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
    namespace = "io.element.android.libraries.feed.api"
}

dependencies {
    api(projects.libraries.platformsync.api)
    api(projects.libraries.spiralrules)
    api(libs.kotlinx.collections.immutable)
    implementation(libs.coroutines.core)
    implementation(projects.libraries.androidutils)

    testCommonDependencies(libs)
    testImplementation(projects.libraries.feed.test)
}
