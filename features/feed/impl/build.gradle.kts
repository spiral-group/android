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
    namespace = "io.element.android.features.feed.impl"
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    api(projects.features.feed.api)
    implementation(projects.features.hometabs.api)
    // An author's Message: the chat found or made as everywhere else (W12 § 6.6)
    implementation(projects.features.startchat.api)
    // Element's words for unblocking a person
    implementation(projects.features.userprofile.shared)
    implementation(projects.libraries.dateformatter.api)
    implementation(projects.libraries.feed.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.core)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.matrixui)
    // A post shared into chats: the chat picker, and the open chat's room reused (W12 § 6.10)
    implementation(projects.libraries.roomselect.api)
    implementation(projects.services.appnavstate.api)
    // The feed's section of the notification settings (W12 § 6.11)
    implementation(projects.features.preferences.api)
    implementation(projects.libraries.platformsync.api)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.spiralpush.api)
    implementation(projects.libraries.testtags)
    implementation(projects.libraries.uiStrings)
    implementation(projects.services.toolbox.api)
    implementation(libs.kotlinx.collections.immutable)

    testCommonDependencies(libs, true)
    testImplementation(projects.features.feed.test)
    testImplementation(projects.features.hometabs.test)
    testImplementation(projects.features.startchat.test)
    testImplementation(projects.libraries.feed.test)
    // The session's store and engagement themselves, for the rules a screen must never get round (a refused like, a send once)
    testImplementation(projects.libraries.feed.impl)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.services.toolbox.test)
    testImplementation(projects.services.appnavstate.test)
}
