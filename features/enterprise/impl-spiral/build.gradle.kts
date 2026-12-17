import extension.setupDependencyInjection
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
    namespace = "io.element.android.features.enterprise.spiral"
}

setupDependencyInjection()

dependencies {
    api(projects.features.enterprise.api)
    implementation(projects.appconfig)
    implementation(libs.coroutines.core)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.compound)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.platformsync.api)

    testCommonDependencies(libs)
    testImplementation(projects.features.enterprise.test)
    testImplementation(projects.libraries.matrix.test)
}
