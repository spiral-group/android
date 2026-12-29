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
    namespace = "io.element.android.features.roomtools.impl"
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    api(projects.features.roomtools.api)
    implementation(projects.features.aiconsent.api)
    implementation(projects.features.spiralcall.api)
    implementation(projects.libraries.agentplatform.api)
    implementation(projects.libraries.agents.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.core)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.spiralrules)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.spiraltools)
    implementation(projects.libraries.testtags)
    implementation(projects.libraries.uiStrings)
    implementation(projects.services.toolbox.api)
    implementation(libs.kotlinx.collections.immutable)

    testCommonDependencies(libs, true)
    testImplementation(projects.features.aiconsent.test)
    testImplementation(projects.features.roomtools.test)
    testImplementation(projects.libraries.agentplatform.test)
    testImplementation(projects.libraries.agents.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.services.toolbox.test)
}
