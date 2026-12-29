/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.eventformatter.api"
}

dependencies {
    implementation(projects.libraries.matrix.api)
    // AGENT-PLATFORM: Spiral's messages in one line (SpiralPlainText)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.libraries.spiralTimeline)
    implementation(projects.libraries.spiralrules)
    // AGENT-PLATFORM: a tools change in the room list, worded as the timeline's row
    implementation(projects.libraries.agents.api)
    // AGENT-PLATFORM: a call's words, Element's and Spiral's (SpiralCallWords)
    implementation(projects.libraries.uiStrings)
}
