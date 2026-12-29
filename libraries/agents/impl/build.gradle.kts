import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.agents.impl"
}

setupDependencyInjection()

dependencies {
    api(projects.libraries.agents.api)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.coroutines.core)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.serialization.json)
    implementation(libs.timber)
    implementation(projects.libraries.agentplatform.api)
    implementation(projects.libraries.core)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.spiralStrings)

    testCommonDependencies(libs)
    testImplementation(projects.libraries.agentplatform.test)
    testImplementation(projects.libraries.agents.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.preferences.impl)
    testImplementation(projects.libraries.sessionStorage.api)
}
