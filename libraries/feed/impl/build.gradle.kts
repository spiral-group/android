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
    namespace = "io.element.android.libraries.feed.impl"
}

setupDependencyInjection()

dependencies {
    api(projects.libraries.feed.api)
    implementation(libs.coroutines.core)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.serialization.json)
    implementation(projects.libraries.agentplatform.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.preferences.api)
    implementation(libs.androidx.datastore.preferences)
    implementation(projects.libraries.core)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)

    testCommonDependencies(libs)
    testImplementation(projects.libraries.agentplatform.test)
    testImplementation(projects.libraries.feed.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.preferences.impl)
    testImplementation(projects.libraries.sessionStorage.api)
}
