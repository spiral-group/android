/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.jvm-library")
}

dependencies {
    api(libs.coroutines.core)
    implementation(libs.jsoup)
    implementation(libs.serialization.json)
    implementation(projects.libraries.spiralrules)
    testImplementation(libs.test.junit)
    testImplementation(libs.test.truth)
}
