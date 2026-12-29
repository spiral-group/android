import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

plugins {
    id("io.element.android-library")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.element.android.libraries.spiralcontacts.impl"
}

setupDependencyInjection()

dependencies {
    api(projects.libraries.spiralcontacts.api)
    implementation(libs.androidx.corektx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.coroutines.core)
    implementation(libs.google.libphonenumber)
    implementation(libs.serialization.json)
    implementation(projects.features.enterprise.api)
    implementation(projects.features.lockscreen.api)
    implementation(projects.libraries.agentplatform.api)
    implementation(projects.libraries.core)
    implementation(projects.libraries.cryptography.api)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.services.toolbox.api)

    testCommonDependencies(libs)
    testImplementation(projects.features.lockscreen.test)
    testImplementation(projects.libraries.agentplatform.test)
    testImplementation(projects.libraries.cryptography.impl)
    testImplementation(projects.libraries.cryptography.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.preferences.impl)
    testImplementation(projects.libraries.sessionStorage.test)
    testImplementation(projects.libraries.spiralcontacts.test)
    testImplementation(projects.services.toolbox.test)

    // The matcher with Rust's own rounds and the real Keystore (ContactMatcherOnDeviceTest)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.test.truth)
    androidTestImplementation(projects.libraries.cryptography.impl)
    androidTestImplementation(projects.libraries.matrix.impl)
    androidTestImplementation(projects.libraries.matrix.test)
    androidTestImplementation(projects.libraries.sessionStorage.test)
    androidTestImplementation(projects.libraries.spiralcontacts.test)
    androidTestImplementation(projects.services.toolbox.test)
}
