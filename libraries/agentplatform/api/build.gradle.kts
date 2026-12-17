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
    namespace = "io.element.android.libraries.agentplatform.api"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }

    sourceSets {
        named("main") {
            // Written by tools/spiral/openapi/generate.py and committed.
            kotlin.directories.add("src/generated/kotlin")
        }
    }
}

// Fails when the committed sources are not what the generator makes of the committed spec, or the generator's own tests fail.
val checkGeneratedPlatformApi by tasks.registering(Exec::class) {
    group = "verification"
    workingDir = rootDir.resolve("tools/spiral/openapi")
    commandLine("sh", "-c", "python3 -m unittest -q test_generate && python3 generate.py --check")
}

tasks.named("check") { dependsOn(checkGeneratedPlatformApi) }

dependencies {
    api(platform(libs.network.okhttp.bom))
    api(libs.network.okhttp)
    api(platform(libs.network.retrofit.bom))
    api(libs.network.retrofit)
    api(libs.serialization.json)
    implementation(libs.coroutines.core)
    implementation(projects.libraries.matrix.api)

    testImplementation(libs.coroutines.test)
    testImplementation(libs.test.junit)
    testImplementation(libs.test.truth)
}
