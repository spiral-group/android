/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.jvm-library")
}

// What stays of room tools in the app: language codes and search (A14). The rules are the SDK's (libraries/agents/api tools).
dependencies {
    testImplementation(libs.serialization.json)
    testImplementation(libs.test.junit)
    testImplementation(libs.test.truth)
}
