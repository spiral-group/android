/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
    id("kotlin-parcelize")
}

android {
    namespace = "io.element.android.features.feed.api"
}

dependencies {
    api(projects.libraries.architecture)
    api(projects.libraries.matrix.api)
}
