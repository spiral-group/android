/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-compose-library")
    id("kotlin-parcelize")
}

android {
    namespace = "io.element.android.features.spiralcatalog.api"
}

dependencies {
    api(projects.features.spiralpost.api)
    api(projects.libraries.architecture)
}
