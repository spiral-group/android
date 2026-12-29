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
    namespace = "io.element.android.features.home.impl"

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    implementation(projects.appconfig)
    implementation(projects.libraries.core)
    implementation(projects.libraries.agents.api) // AGENT-PLATFORM
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.encryptedDb)
    implementation(libs.serialization.json)
    implementation(projects.libraries.featureflag.api)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.testtags)
    implementation(projects.libraries.uiStrings)
    implementation(projects.libraries.uiUtils) // AGENT-PLATFORM
    implementation(projects.libraries.dateformatter.api)
    implementation(projects.libraries.eventformatter.api)
    implementation(projects.libraries.indicator.api)
    implementation(projects.libraries.deeplink.api)
    implementation(projects.libraries.fullscreenintent.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.push.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.spiralStrings) // AGENT-PLATFORM
    implementation(projects.libraries.spiralrules) // AGENT-PLATFORM
    implementation(projects.libraries.spiralconnection) // AGENT-PLATFORM: the chats' «Connecting…», one source with the room header
    implementation(projects.features.announcement.api)
    implementation(projects.features.call.api) // AGENT-PLATFORM: whether this device is in a chat's call
    implementation(projects.features.hometabs.api) // AGENT-PLATFORM
    implementation(projects.features.invite.api)
    implementation(projects.features.leaveroom.api)
    implementation(projects.features.rageshake.api)
    implementation(projects.services.analytics.api)
    implementation(libs.androidx.datastore.preferences)
    implementation(projects.features.preferences.impl)
    implementation(projects.features.reportroom.api)
    implementation(projects.features.rolesandpermissions.api)
    implementation(projects.features.startchat.api) // AGENT-PLATFORM (1.0.5): Chats' search starts a chat as Start chat does
    implementation(projects.libraries.usersearch.api) // AGENT-PLATFORM (1.0.5): «People in Spiral» from the user directory
    implementation(projects.libraries.previewutils)
    api(projects.features.home.api)

    testCommonDependencies(libs, true)
    testImplementation(projects.features.announcement.test)
    testImplementation(projects.features.call.test) // AGENT-PLATFORM
    testImplementation(projects.libraries.agents.test) // AGENT-PLATFORM
    testImplementation(projects.features.hometabs.test) // AGENT-PLATFORM
    testImplementation(projects.features.invite.test)
    testImplementation(projects.features.networkmonitor.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.featureflag.test)
    testImplementation(projects.libraries.dateformatter.test)
    testImplementation(projects.libraries.eventformatter.test)
    testImplementation(projects.libraries.indicator.test)
    testImplementation(projects.libraries.preferences.test)
    testImplementation(projects.libraries.sessionStorage.test)
    testImplementation(projects.libraries.push.test)
    testImplementation(projects.services.analytics.test)
    testImplementation(projects.features.startchat.test) // AGENT-PLATFORM
    testImplementation(projects.libraries.usersearch.test) // AGENT-PLATFORM
}
