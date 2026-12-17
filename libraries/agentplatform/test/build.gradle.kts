/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.agentplatform.test"

    sourceSets {
        named("main") {
            // Written by tools/spiral/openapi/generate.py and committed.
            kotlin.directories.add("src/generated/kotlin")
        }
    }
}

dependencies {
    api(projects.libraries.agentplatform.api)
    implementation(projects.tests.testutils)
}
