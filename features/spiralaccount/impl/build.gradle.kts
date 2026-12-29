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
    namespace = "io.element.android.features.spiralaccount.impl"
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    api(projects.features.spiralaccount.api)
    testImplementation(projects.features.spiralaccount.test)
    implementation(projects.features.enterprise.api)
    implementation(projects.features.links.api)
    implementation(projects.features.lockscreen.api)
    implementation(projects.features.logout.api)
    implementation(projects.libraries.agentplatform.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.core)
    implementation(projects.libraries.dateformatter.api)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.di)
    implementation(projects.libraries.indicator.api)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.spiralcontacts.api)
    implementation(projects.libraries.spiralrules)
    implementation(projects.libraries.testtags)
    implementation(projects.libraries.uiStrings)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.datastore.preferences)

    testCommonDependencies(libs, true)
    testImplementation(projects.features.enterprise.test)
    testImplementation(projects.features.lockscreen.test)
    testImplementation(projects.libraries.agentplatform.test)
    testImplementation(projects.libraries.indicator.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.preferences.impl)
    testImplementation(projects.libraries.sessionStorage.test)
    testImplementation(projects.libraries.spiralcontacts.test)
}
