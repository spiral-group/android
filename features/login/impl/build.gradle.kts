import extension.buildConfigFieldStr
import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2024 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

plugins {
    id("io.element.android-compose-library")
    id("kotlin-parcelize")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.element.android.features.login.impl"

    // AGENT-PLATFORM: no Element mobile links, so no elementMobileLinkPath

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        val elementClassicPackageKey = "elementClassicPackage"
        val elementClassicPackage = "im.vector.app"
        val elementClassicPackageDebug = "$elementClassicPackage.debug"
        val elementClassicPackageNightly = "$elementClassicPackage.nightly"
        getByName("release") {
            manifestPlaceholders[elementClassicPackageKey] = elementClassicPackage
            buildConfigFieldStr(elementClassicPackageKey, elementClassicPackage)
        }
        getByName("debug") {
            manifestPlaceholders[elementClassicPackageKey] = elementClassicPackageDebug
            buildConfigFieldStr(elementClassicPackageKey, elementClassicPackageDebug)
        }
        register("nightly") {
            matchingFallbacks += listOf("release")
            manifestPlaceholders[elementClassicPackageKey] = elementClassicPackageNightly
            buildConfigFieldStr(elementClassicPackageKey, elementClassicPackageNightly)
        }
    }
}

setupDependencyInjection()

dependencies {
    implementation(projects.appconfig)
    implementation(projects.features.agecheck.api) // AGENT-PLATFORM
    implementation(projects.features.enterprise.api)
    implementation(projects.features.links.api) // AGENT-PLATFORM: the invitation the start screen shows
    implementation(projects.features.preferences.api)
    implementation(projects.features.rageshake.api)
    implementation(projects.libraries.core)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.testtags)
    implementation(projects.libraries.uiStrings)
    implementation(projects.libraries.permissions.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.qrcode)
    implementation(projects.libraries.oauth.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.uiUtils)
    implementation(projects.libraries.spiralStrings) // AGENT-PLATFORM
    implementation(libs.androidx.browser)
    // AGENT-PLATFORM: no androidx.webkit outside `:posts`' host (W9 § 8); upstream's web account creation is gone
    api(projects.features.login.api)

    testCommonDependencies(libs, true)
    testImplementation(projects.features.agecheck.test) // AGENT-PLATFORM
    testImplementation(projects.features.enterprise.test)
    testImplementation(projects.features.links.test) // AGENT-PLATFORM
    testImplementation(projects.features.preferences.test)
    testImplementation(projects.libraries.preferences.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.oauth.impl) // AGENT-PLATFORM
    testImplementation(projects.libraries.oauth.test)
    testImplementation(projects.libraries.permissions.test)
    testImplementation(projects.libraries.sessionStorage.test)
    testImplementation(libs.androidx.camera.camera2)
    testImplementation(libs.androidx.camera.lifecycle)
}
