/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

import extension.setupDependencyInjection
import extension.testCommonDependencies

plugins {
    id("io.element.android-compose-library")
    id("kotlin-parcelize")
}

android {
    namespace = "io.element.android.features.agents.impl"
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    api(projects.features.agents.api)
    implementation(projects.features.hometabs.api)
    implementation(projects.features.roomtools.api)
    implementation(projects.features.verifysession.api)
    implementation(projects.libraries.agents.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.core)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.mediapickers.api)
    implementation(projects.libraries.mediaupload.api)
    implementation(projects.libraries.permissions.api)
    implementation(projects.libraries.platformsync.api)
    implementation(projects.libraries.roomselect.api)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.spiralpush.api)
    implementation(projects.libraries.testtags)
    implementation(projects.libraries.uiStrings)
    implementation(projects.services.toolbox.api)
    implementation(libs.kotlinx.collections.immutable)

    testCommonDependencies(libs, true)
    testImplementation(projects.features.hometabs.test)
    testImplementation(projects.features.roomtools.test)
    testImplementation(projects.libraries.agents.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.mediapickers.test)
    testImplementation(projects.libraries.mediaupload.test)
    testImplementation(projects.libraries.permissions.test)
    testImplementation(projects.services.toolbox.test)
}
