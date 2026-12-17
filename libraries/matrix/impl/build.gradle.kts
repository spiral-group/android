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
    id("io.element.android-library")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.element.android.libraries.matrix.impl"

    // AGENT-PLATFORM: the W9 vectors run on a device through the SDK's own Kotlin bindings (I2b, W9 § 11.1); one copy of them, spiralrules'
    sourceSets {
        named("androidTest") {
            assets.directories.add("../../spiralrules/src/test/resources/vectors")
        }
    }
}

setupDependencyInjection()

dependencies {
    // AGENT-PLATFORM: Spiral's Kotlin SDK in every variant, its sha256 pinned (settings.gradle.kts, gradle/verification-metadata.xml).
    // Upstream's local route (libraries/rustsdk/matrix-rust-sdk.aar, linked in debug whenever it exists) is gone: an unverified,
    // possibly stale AAR would replace the SDK without a word.
    implementation(libs.matrix.sdk)
    // Disabled until the platform verifier is ready for production. See CertificateVerifier.kt.
//    implementation(variantOf(libs.rustls.platform.verifier) { artifactType("aar") })

    // AGENT-PLATFORM: no element-call RTC core and no MatrixBackend for it: Spiral's calls use SpiralRtcSession (K1-K3 § 6.2)

    implementation(projects.appconfig)
    implementation(projects.features.enterprise.api)
    implementation(projects.features.networkmonitor.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.di)
    implementation(projects.libraries.featureflag.api)
    implementation(projects.libraries.network)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.workmanager.api)
    implementation(projects.services.analytics.api)
    implementation(projects.services.toolbox.api)
    api(projects.libraries.matrix.api)
    implementation(projects.libraries.core)
    implementation(projects.libraries.spiralrules) // AGENT-PLATFORM: the one agent id rule
    implementation(projects.libraries.spiralStrings) // AGENT-PLATFORM: the language a line the SDK words for a reader is asked in
    // AGENT-PLATFORM: Spiral's platform sync (R1) is the SDK's, so its cores are made here, over the raw client, as the call's backend is
    implementation(projects.libraries.platformsync.api)
    implementation(projects.libraries.feed.api)
    implementation(projects.libraries.agents.api)
    api(projects.libraries.spirallinks) // AGENT-PLATFORM: the one reader and writer of Spiral's links, which the graph provides
    implementation(variantOf(libs.jna) { artifactType("aar") })
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.serialization.json)
    implementation(libs.androidx.lifecycle.process)

    testCommonDependencies(libs)
    testImplementation(projects.features.enterprise.test)
    testImplementation(projects.features.networkmonitor.test)
    testImplementation(projects.libraries.featureflag.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.previewutils)
    testImplementation(projects.libraries.sessionStorage.test)
    testImplementation(projects.libraries.workmanager.test)
    testImplementation(projects.services.analytics.test)
    testImplementation(projects.services.toolbox.test)

    // AGENT-PLATFORM: the vectors through the FFI, instrumented
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.test.truth)
    androidTestImplementation(libs.serialization.json)
}
