/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

import extension.setupDependencyInjection
import extension.testCommonDependencies

plugins {
    id("io.element.android-library")
}

// Google Play's install referrer (AD17, W2 § 11). The app takes it in its gplay flavour only: the F-Droid build has no Google code.
// Only debug and release, the two source sets of debugInstallReferrer: the app's nightly falls back to release.
android {
    namespace = "io.element.android.libraries.installreferrer"
}

setupDependencyInjection()

dependencies {
    implementation(projects.features.links.api)
    implementation(projects.libraries.di)
    implementation(libs.coroutines.core)
    implementation(libs.google.installreferrer)

    testCommonDependencies(libs)
}
