/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:Suppress("UnstableApiUsage")

import extension.allFeaturesApi
import extension.setupDependencyInjection
import extension.testCommonDependencies

plugins {
    id("io.element.android-compose-library")
    id("kotlin-parcelize")
}

android {
    namespace = "io.element.android.appnav"
    // AGENT-PLATFORM: the splash surfaces are drawn in tests, on the activity of the test manifest (A12-3)
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    allFeaturesApi(project)

    implementation(projects.libraries.core)
    implementation(projects.libraries.accountselect.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.deeplink.api)
    implementation(projects.libraries.featureflag.api)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.oauth.api)
    implementation(projects.libraries.permissions.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.push.api)
    implementation(projects.libraries.pushproviders.api)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.matrixmedia.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.uiCommon)
    implementation(projects.libraries.uiStrings)
    implementation(projects.features.login.api)
    implementation(projects.features.links.api) // AGENT-PLATFORM
    implementation(projects.libraries.spiralStrings) // AGENT-PLATFORM
    implementation(projects.libraries.spiralcontacts.api) // AGENT-PLATFORM: the way back of the page that confirms a phone number

    implementation(libs.coil)

    implementation(projects.features.announcement.api)
    implementation(projects.features.ftue.api)
    implementation(projects.features.aiconsent.api) // AGENT-PLATFORM
    implementation(projects.features.agecheck.api) // AGENT-PLATFORM
    implementation(projects.features.agents.api) // AGENT-PLATFORM
    implementation(projects.libraries.spiralpush.api) // AGENT-PLATFORM: what a direct notification's tap opens (A13 § 8)
    implementation(projects.features.spiralinvite.api) // AGENT-PLATFORM
    implementation(projects.features.feed.api) // AGENT-PLATFORM
    implementation(projects.features.spiralaccount.api) // AGENT-PLATFORM: the words of a phone link nobody here asked for
    implementation(projects.features.spiralcall.api) // AGENT-PLATFORM: the call bar (K1-K3 § 6.7)
    implementation(projects.features.linknewdevice.api)
    implementation(projects.features.migration.api)
    implementation(projects.features.share.api)
    implementation(projects.features.spiralcatalog.api) // AGENT-PLATFORM: a catalogue link (I7c)
    implementation(projects.libraries.roomselect.api) // AGENT-PLATFORM: its room picker (I7c)

    implementation(projects.services.apperror.api)
    implementation(projects.services.appnavstate.api)
    implementation(projects.services.analytics.api)

    testCommonDependencies(libs, true) // AGENT-PLATFORM: the splash surfaces are drawn in tests (A12-3)
    testImplementation(projects.features.login.test)
    testImplementation(projects.features.links.test) // AGENT-PLATFORM
    testImplementation(projects.features.share.test)
    testImplementation(projects.libraries.accountselect.test)
    testImplementation(projects.libraries.featureflag.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.matrixmedia.test)
    testImplementation(projects.libraries.oauth.test)
    testImplementation(projects.libraries.deeplink.impl) // AGENT-PLATFORM: the app's own resolvers against a hostile intent
    testImplementation(projects.libraries.oauth.impl) // AGENT-PLATFORM
    testImplementation(projects.libraries.permissions.test)
    testImplementation(projects.libraries.preferences.test)
    testImplementation(projects.libraries.push.test)
    testImplementation(projects.libraries.pushproviders.test)
    testImplementation(projects.libraries.sessionStorage.test)
    testImplementation(projects.libraries.spiralcontacts.test) // AGENT-PLATFORM
    testImplementation(projects.features.announcement.test)
    testImplementation(projects.features.agecheck.test) // AGENT-PLATFORM
    testImplementation(projects.features.agents.test) // AGENT-PLATFORM
    testImplementation(projects.features.feed.test) // AGENT-PLATFORM
    testImplementation(projects.libraries.agents.test) // AGENT-PLATFORM
    testImplementation(projects.features.createroom.test) // AGENT-PLATFORM
    testImplementation(projects.features.enterprise.test) // AGENT-PLATFORM
    testImplementation(projects.features.ftue.test) // AGENT-PLATFORM
    testImplementation(projects.features.hometabs.test) // AGENT-PLATFORM
    testImplementation(projects.features.location.test) // AGENT-PLATFORM
    testImplementation(projects.features.verifysession.test) // AGENT-PLATFORM
    testImplementation(projects.features.forward.test)
    testImplementation(projects.features.messages.test)
    testImplementation(projects.features.migration.test)
    testImplementation(projects.features.networkmonitor.test)
    testImplementation(projects.features.preferences.test)
    testImplementation(projects.features.rageshake.test)
    testImplementation(projects.features.signedout.test)
    testImplementation(projects.services.apperror.test)
    testImplementation(projects.services.appnavstate.test)
    testImplementation(projects.services.appnavstate.impl) // AGENT-PLATFORM: the app's own holder of rooms in the restore tests
    testImplementation(projects.services.analytics.test)
}
