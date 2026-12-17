/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.spiralpush.api"
}

dependencies {
    api(libs.androidx.corektx)
    api(libs.coroutines.core)
    api(libs.androidx.lifecycle.runtime)
    implementation(projects.libraries.matrix.api)
}
