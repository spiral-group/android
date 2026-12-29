/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

// The call's pure core (K1–K3 § 4.1): rules, the state machine, derivation. No Android, no LiveKit, no coroutines.
plugins {
    id("io.element.jvm-library")
}

dependencies {
    implementation(projects.libraries.spiralrules)
    testImplementation(libs.serialization.json)
    testImplementation(libs.test.junit)
    testImplementation(libs.test.truth)
}
