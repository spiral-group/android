/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

// What the rest of the app sees of Spiral's calls (W7 § 10.1): the call bar's host, drawn around the logged-in screens, and the page of a
// chat's «Call translation» tool, opened from the chat's tools (W8 § 11.5).
plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.spiralcall.api"
}

dependencies {
    api(projects.libraries.agents.api)
    api(projects.libraries.architecture)
    api(projects.libraries.matrix.api)
    api(libs.coroutines.core)
}
