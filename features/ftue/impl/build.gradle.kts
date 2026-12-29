import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023, 2024 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

plugins {
    id("io.element.android-compose-library")
    id("kotlin-parcelize")
}

android {
    namespace = "io.element.android.features.ftue.impl"

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    api(projects.features.ftue.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.core)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.uiCommon)
    implementation(projects.libraries.uiStrings)
    implementation(projects.features.analytics.api)
    implementation(projects.features.logout.api)
    implementation(projects.features.securebackup.api)
    implementation(projects.features.verifysession.api)
    implementation(projects.services.analytics.api)
    implementation(projects.features.lockscreen.api)
    implementation(projects.libraries.permissions.api)
    implementation(projects.libraries.permissions.noop)
    implementation(projects.services.toolbox.api)
    implementation(projects.appconfig)
    implementation(projects.features.aiconsent.api) // AGENT-PLATFORM
    implementation(projects.libraries.sessionStorage.api) // AGENT-PLATFORM
    implementation(projects.libraries.spiralStrings) // AGENT-PLATFORM
    implementation(projects.libraries.spiralpush.api) // AGENT-PLATFORM: A13 § 5.5
    implementation(projects.libraries.testtags) // AGENT-PLATFORM
    implementation(projects.libraries.uiUtils) // AGENT-PLATFORM: TalkBack stops the identity page's shimmer
    implementation(projects.libraries.agentplatform.api) // AGENT-PLATFORM: who invited the person (A12-4)
    implementation(libs.androidx.datastore.preferences) // AGENT-PLATFORM: the invite welcome's flags

    testCommonDependencies(libs, true)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.services.analytics.test)
    testImplementation(projects.services.analytics.noop)
    testImplementation(projects.libraries.permissions.test)
    testImplementation(projects.libraries.preferences.test)
    testImplementation(projects.libraries.preferences.impl) // AGENT-PLATFORM: the one store per account file
    testImplementation(projects.features.lockscreen.test)
    testImplementation(projects.services.toolbox.test)
    testImplementation(projects.features.aiconsent.test) // AGENT-PLATFORM
    testImplementation(projects.features.securebackup.impl) // AGENT-PLATFORM: Back on the real key page
    testImplementation(projects.libraries.sessionStorage.test) // AGENT-PLATFORM
    testImplementation(projects.libraries.agentplatform.test) // AGENT-PLATFORM
    testImplementation(libs.serialization.json) // AGENT-PLATFORM
}
