import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.platformsync.impl"
}

setupDependencyInjection()

dependencies {
    api(projects.libraries.platformsync.api)
    implementation(libs.coroutines.core)
    implementation(projects.libraries.core)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.services.appnavstate.api)
    implementation(projects.features.networkmonitor.api)

    testCommonDependencies(libs)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.platformsync.test)
    testImplementation(projects.services.appnavstate.test)
    testImplementation(projects.features.networkmonitor.test)
}
