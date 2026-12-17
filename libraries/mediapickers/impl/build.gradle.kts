import extension.setupDependencyInjection
import extension.testCommonDependencies // AGENT-PLATFORM: tests of SpiralPickerTripLauncher (N9)

/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023, 2024 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

plugins {
    id("io.element.android-compose-library")
}

setupDependencyInjection(generateNodeFactories = false)

android {
    namespace = "io.element.android.libraries.mediapickers.impl"
}

dependencies {
    implementation(projects.libraries.di)
    // AGENT-PLATFORM: SpiralPickerTrip, the lock screen's picker exemption (N9)
    implementation(projects.libraries.core)
    api(projects.libraries.mediapickers.api)

    // AGENT-PLATFORM: tests of SpiralPickerTripLauncher (N9)
    testCommonDependencies(libs)
}
