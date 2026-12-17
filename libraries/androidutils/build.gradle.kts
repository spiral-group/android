import config.SpiralServer // AGENT-PLATFORM
import extension.buildConfigFieldStr // AGENT-PLATFORM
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
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.androidutils"

    buildFeatures {
        buildConfig = true
    }

    // AGENT-PLATFORM: the host of the build's own links, for the guards of SystemUtils and ChromeCustomTab (W2, § 5.5). This module
    // can't read appconfig's: matrix/api depends on this one, and appconfig on matrix/api.
    defaultConfig {
        buildConfigFieldStr(name = "SPIRAL_LINK_HOST", value = SpiralServer.current.serverName)
    }

    // AGENT-PLATFORM: the guards' tests read the toast's text
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

setupDependencyInjection()

dependencies {
    implementation(projects.libraries.di)

    implementation(projects.libraries.core)
    implementation(projects.libraries.spirallinks) // AGENT-PLATFORM
    implementation(projects.services.toolbox.api)
    implementation(libs.timber)
    implementation(libs.androidx.corektx)
    implementation(libs.androidx.activity.activity)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.serialization.json)
    api(libs.androidx.browser)

    testCommonDependencies(libs)
    testImplementation(libs.coroutines.core)
    testImplementation(projects.services.toolbox.test)
}
