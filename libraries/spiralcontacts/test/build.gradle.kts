/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.spiralcontacts.test"
}

dependencies {
    api(projects.libraries.spiralcontacts.api)
    implementation(libs.coroutines.core)
}
