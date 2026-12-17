/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 * Modified 2026 by the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

plugins {
    id("io.element.android-library")
}

android {
    namespace = "io.element.android.libraries.spiral.strings"

    lint {
        disable += "Typos"
        // Whether a key is a plural is iOS's choice, where the strings come from
        disable += "PluralsCandidate"
    }
}
