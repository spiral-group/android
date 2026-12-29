import config.SpiralServer
import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

// Spiral's rows on a phone-book contact's card (Android 1.0.1 T4, core-telecom-and-contacts.md § 4): the account, the sync adapter the
// contacts app reads them through, the rows mirrored from phone lookup's match store, and the activity a tap on a row opens.
plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.features.spiralcontactcard.impl"

    buildFeatures {
        resValues = true
    }

    // One account type per installed build, so that two builds of the same server never claim the same type: the second one's
    // authenticator would be ignored and its rows never written. A nightly or benchmark build takes release's.
    val accountType = "${SpiralServer.current.applicationId}.account"
    buildTypes {
        getByName("debug") {
            resValue("string", "spiral_contact_card_account_type", "${SpiralServer.current.applicationId}.debug.account")
        }
        getByName("release") {
            resValue("string", "spiral_contact_card_account_type", accountType)
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    implementation(libs.androidx.activity.activity)
    implementation(libs.androidx.corektx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.coroutines.core)
    implementation(projects.features.call.api)
    implementation(projects.features.enterprise.api)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.core)
    implementation(projects.libraries.deeplink.api)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.spiralcontacts.api)
    implementation(projects.libraries.spirallinks)
    implementation(projects.libraries.uiStrings)

    testCommonDependencies(libs)
    testImplementation(projects.features.call.test)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.sessionStorage.test)
    testImplementation(projects.libraries.spiralcontacts.test)

    // The provider through the phone's real contacts provider, on the emulator (ContactCardOnDeviceTest)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.test.truth)
}
