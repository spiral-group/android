/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

import extension.setupDependencyInjection
import extension.testCommonDependencies

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.spiralpost.impl"
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    api(projects.features.spiralpost.api)
    // The posts host and its `:posts` process (I3b); I3d's registry drives it from here. `api`: the app's graph injects its connection
    api(projects.features.spiralpost.host)
    implementation(projects.features.startchat.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.core)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.spiralrules)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.uiStrings)
    implementation(projects.services.appnavstate.api)
    implementation(projects.services.toolbox.api)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.serialization.json)
    // Debug builds only: adb publishes a post through the publisher (I5's live check), as the push injector does for pushes
    debugImplementation(projects.libraries.sessionStorage.api)

    testCommonDependencies(libs, true)
    testImplementation(libs.kotlinx.collections.immutable)
    testImplementation(projects.features.spiralpost.test)
    testImplementation(projects.features.startchat.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.preferences.test)
    testImplementation(projects.services.toolbox.test)
    testImplementation(projects.services.appnavstate.test)
}
