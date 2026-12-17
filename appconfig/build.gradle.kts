import config.BuildTimeConfig
import config.SpiralServer // AGENT-PLATFORM
import extension.buildConfigFieldStr
import extension.testCommonDependencies // AGENT-PLATFORM

/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2024 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */
plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.appconfig"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        buildConfigFieldStr(
            name = "URL_POLICY",
            value = BuildTimeConfig.URL_POLICY ?: "", // AGENT-PLATFORM: not Element's cookie policy
        )
        buildConfigFieldStr(
            name = "BUG_REPORT_URL",
            value = BuildTimeConfig.BUG_REPORT_URL ?: "", // AGENT-PLATFORM: not Element's rageshake server
        )
        buildConfigFieldStr(
            name = "BUG_REPORT_APP_NAME",
            value = BuildTimeConfig.BUG_REPORT_APP_NAME ?: "", // AGENT-PLATFORM: not Element's rageshake app
        )
        // AGENT-PLATFORM: the values of SpiralEnvironment.
        with(SpiralServer.current) {
            buildConfigFieldStr(name = "SPIRAL_SERVER", value = name)
            buildConfigFieldStr(name = "SPIRAL_SERVER_NAME", value = serverName)
            buildConfigFieldStr(name = "SPIRAL_HOMESERVER_URL", value = homeserverUrl)
            buildConfigFieldStr(name = "SPIRAL_PLATFORM_URL", value = platformUrl)
            buildConfigFieldStr(name = "SPIRAL_IDENTITY_HOST", value = identityHost)
            buildConfigFieldStr(name = "SPIRAL_BASE_URL", value = baseUrl)
            buildConfigFieldStr(name = "SPIRAL_PUSH_GATEWAY_URL", value = pushGatewayUrl)
        }
    }
}

dependencies {
    implementation(libs.androidx.annotationjvm)
    implementation(libs.androidx.corektx)
    implementation(projects.libraries.matrix.api)

    testCommonDependencies(libs) // AGENT-PLATFORM
}
