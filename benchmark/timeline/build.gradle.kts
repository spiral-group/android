/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

// The timeline's macrobenchmarks (A15 § 10.1, W3 § 18). They drive the `benchmark` build of :app, signed in by hand once on
// the device, against rooms seeded on the local dev stack (BASELINE.md says how). Results: BASELINE.md.
plugins {
    id("com.android.test")
    id("io.element.android-common") // detekt and ktlint: the root build no longer applies them to every project
}

android {
    namespace = "md.spiral.benchmark.timeline"
    compileSdk = Versions.COMPILE_SDK
    compileSdkMinor = Versions.COMPILE_SDK_MINOR
    defaultConfig {
        minSdk = 28
        targetSdk = Versions.TARGET_SDK
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // There is no phone yet: an emulator's numbers are relative ones only, and say so in BASELINE.md.
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
        missingDimensionStrategy("store", "gplay")
    }
    buildTypes {
        register("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
        }
    }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
    compileOptions {
        sourceCompatibility = Versions.javaVersion
        targetCompatibility = Versions.javaVersion
    }
}

kotlin {
    jvmToolchain {
        languageVersion = Versions.javaLanguageVersion
    }
}

androidComponents {
    beforeVariants { it.enable = it.buildType == "benchmark" }
}

dependencies {
    // AD65: Macrobenchmark only; it brings UiAutomator (2.3.0) and JUnit as its api
    implementation(libs.test.benchmark.macro)
    implementation(libs.androidx.test.ext.junit)
}
