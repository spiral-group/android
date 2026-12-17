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

// Google Play's Age Signals (docs/DESIGNS/age-signal-check.md). The app takes it in its gplay flavour only: the F-Droid build has no
// Google code, and with no store to ask its age check never closes anything.
android {
    namespace = "io.element.android.libraries.agesignals"
}

setupDependencyInjection()

dependencies {
    implementation(projects.features.agecheck.api)
    implementation(projects.libraries.core)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(libs.coroutines.core)
    implementation(libs.google.agesignals)

    testCommonDependencies(libs)
}
