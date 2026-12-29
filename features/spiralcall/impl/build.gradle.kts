import extension.buildConfigFieldStr
import extension.locales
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
    id("kotlin-parcelize")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.element.android.features.spiralcall.impl"

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        // The locales the app ships (the app's localeFilters): the language its strings are shown in is one of them (W8 § 3.2)
        buildConfigFieldStr(name = "SHIPPED_LOCALES", value = locales.joinToString(","))
    }
}

setupDependencyInjection()

dependencies {
    api(libs.livekit.android)
    // LiveKit's protobuf runtime, which ships with LiveKit: compiled against only, for `LivekitModels.Encryption.Type.NONE`
    compileOnly(libs.livekit.protobuf.javalite)
    api(projects.features.spiralcall.core)
    api(projects.libraries.matrix.api)
    api(projects.features.spiralcall.api)
    implementation(projects.features.aiconsent.api)
    implementation(projects.features.call.api)
    implementation(projects.features.enterprise.api)
    implementation(projects.features.networkmonitor.api)
    implementation(projects.features.roomtools.api)
    implementation(projects.libraries.agentplatform.api)
    implementation(projects.libraries.agents.api)
    implementation(projects.libraries.androidutils)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.dateformatter.api)
    implementation(projects.libraries.featureflag.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.testtags)
    implementation(projects.libraries.uiStrings)
    implementation(projects.libraries.workmanager.api)
    implementation(projects.libraries.core)
    implementation(projects.libraries.cryptography.api)
    implementation(projects.libraries.spiralcontacts.api)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.matrixui)
    implementation(projects.libraries.di)
    implementation(projects.libraries.push.api)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.spiraltools)
    implementation(projects.libraries.spiralpush.api)
    implementation(projects.services.appnavstate.api)
    implementation(projects.services.toolbox.api)
    implementation(libs.androidx.corektx)
    implementation(libs.androidx.coretelecom)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.coroutines.core)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.serialization.json)

    testCommonDependencies(libs, true)
    testImplementation(libs.livekit.protobuf.javalite)
    testImplementation(projects.services.appnavstate.test)
    testImplementation(projects.features.aiconsent.test)
    testImplementation(projects.features.call.test)
    testImplementation(projects.features.enterprise.test)
    testImplementation(projects.features.networkmonitor.test)
    testImplementation(projects.features.roomtools.test)
    testImplementation(projects.libraries.agentplatform.test)
    testImplementation(projects.libraries.agents.test)
    testImplementation(projects.libraries.featureflag.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.preferences.test)
    testImplementation(projects.libraries.push.test)
    testImplementation(projects.libraries.sessionStorage.test)
    testImplementation(projects.libraries.workmanager.test)
    testImplementation(projects.services.toolbox.test)
    testImplementation(projects.libraries.cryptography.impl)
    testImplementation(projects.libraries.cryptography.test)
    testImplementation(projects.libraries.spiralcontacts.test)

    // T1: Core-Telecom through the platform's Telecom, on the emulator (CoreTelecomOnDeviceTest)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.test.truth)
    androidTestImplementation(libs.coroutines.test)
    // T3: the redial table with the real Keystore (CallLogOnDeviceTest)
    androidTestImplementation(projects.libraries.cryptography.impl)
}
