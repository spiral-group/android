import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.spiralinvite.impl"
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    api(projects.features.spiralinvite.api)
    implementation(projects.libraries.agentplatform.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.core)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.spirallinks)
    implementation(projects.libraries.testtags)
    implementation(projects.libraries.uiStrings)

    testCommonDependencies(libs, true)
    testImplementation(projects.libraries.agentplatform.test)
    testImplementation(projects.libraries.matrix.test)
}
