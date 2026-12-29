/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.spiralcontacts.api"
}

// Phone lookup on the device (Brief 0088, ADR-0100): the hash, the match store and the matcher that the Calls tab, the call log (T3)
// and the contact card (T4) read.
dependencies {
    api(libs.coroutines.core)
    api(projects.libraries.matrix.api)

    testImplementation(libs.test.junit)
    testImplementation(libs.test.truth)
}
