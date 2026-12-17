/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

/**
 * Spiral's own version for Android. It does not follow Element's calendar version, nor the version of the iOS app.
 * Builds are tagged `android-<NAME>-b<BUILD>`.
 *
 * The version code has two digits for each part, so that it only grows: 1.0.0 build 1 is 1_000_001, then times ten plus
 * the ABI digit in `app/build.gradle.kts`.
 */
object SpiralVersion {
    private const val MAJOR = 1
    private const val MINOR = 0
    private const val PATCH = 0

    /** To be increased for every upload to Google Play. Back to 1 when the version changes. */
    private const val BUILD = 1

    val NAME = "$MAJOR.$MINOR.$PATCH"
    val CODE = MAJOR * 1_000_000 + MINOR * 10_000 + PATCH * 100 + BUILD

    init {
        require(MINOR in 0..99 && PATCH in 0..99) { "MINOR and PATCH must be in [0,99]" }
        require(BUILD in 1..99) { "BUILD must be in [1,99]" }
    }
}
