/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

import config.BuildTimeConfig
import extension.buildConfigFieldStr
import extension.testCommonDependencies

plugins {
    id("io.element.android-compose-library")
    id("kotlin-parcelize")
}

android {
    namespace = "io.element.android.features.location.api"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        buildConfigFieldStr(
            name = "MAPTILER_BASE_URL",
            value = BuildTimeConfig.SERVICES_MAPTILER_BASE_URL,
        )
        buildConfigFieldStr(
            name = "MAPTILER_API_KEY",
            value = BuildTimeConfig.SERVICES_MAPTILER_APIKEY, // AGENT-PLATFORM: no maps, so not from the environment either
        )
        buildConfigFieldStr(
            name = "MAPTILER_LIGHT_MAP_ID",
            value = BuildTimeConfig.SERVICES_MAPTILER_LIGHT_MAPID, // AGENT-PLATFORM: no maps, so not from the environment either
        )
        buildConfigFieldStr(
            name = "MAPTILER_DARK_MAP_ID",
            value = BuildTimeConfig.SERVICES_MAPTILER_DARK_MAPID, // AGENT-PLATFORM: no maps, so not from the environment either
        )
    }
}

dependencies {
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.core)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.uiStrings)
    implementation(projects.features.enterprise.api)
    implementation(libs.coil.compose)

    testCommonDependencies(libs)
}
