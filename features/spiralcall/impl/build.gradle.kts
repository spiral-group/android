import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

// Spiral's calls (K1–K3 § 4.1): the transport over LiveKit, the bounded steps, the session, the audio and the service, the
// registry and the ring's rules (K3-5), the call's screen and bar (K3-6). In every build since K3-1.
plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.spiralcall.impl"

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

setupDependencyInjection(generateNodeFactories = false)

dependencies {
    api(libs.livekit.android)
    api(projects.features.spiralcall.core)
    api(projects.libraries.matrix.api)
    api(projects.features.spiralcall.api)
    implementation(projects.features.call.api)
    implementation(projects.features.enterprise.api)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.featureflag.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.uiStrings)
    implementation(projects.libraries.workmanager.api)
    implementation(projects.libraries.core)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.di)
    implementation(projects.libraries.push.api)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.spiralpush.api)
    implementation(projects.services.appnavstate.api)
    implementation(libs.androidx.corektx)
    implementation(libs.coroutines.core)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.serialization.json)

    testCommonDependencies(libs, true)
    testImplementation(projects.services.appnavstate.test)
    testImplementation(projects.features.call.test)
    testImplementation(projects.features.enterprise.test)
    testImplementation(projects.libraries.featureflag.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.preferences.test)
    testImplementation(projects.libraries.push.test)
    testImplementation(projects.libraries.sessionStorage.test)
}
