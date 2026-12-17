/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

import extension.allFeaturesImpl
import extension.allLibrariesImpl
import extension.allServicesImpl
import extension.testCommonDependencies

plugins {
    id("io.element.android-compose-library")
    alias(libs.plugins.paparazzi)
}

android {
    namespace = "spiralui"
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

tasks.withType<Test>().configureEach {
    failOnNoDiscoveredTests = false
    // Paparazzi's layoutlib and Robolectric can't share a run: a Paparazzi run draws only the screenshots, a plain run checks the
    // accessibility rules (the root build leaves `screenshot` out of it), as :libraries:compound does.
    if (gradle.startParameter.taskNames.any { it.contains("paparazzi", ignoreCase = true) }) {
        include("**/screenshot/**")
    }
    // Read when the test JVM starts, not while configuring, so that another preview's name or a lane's scope doesn't miss the
    // configuration cache; the lambda holds only the providers. The same providers are the task's inputs, lazily too: the
    // argument provider alone isn't one, so another scope found the task up to date with the last scope's results.
    val spiralProperties = listOf("spiral.preview", "spiral.variants", "spiral.a11yPackages", "spiral.a11yDump")
        .map { it to providers.gradleProperty(it) }
    spiralProperties.forEach { (name, value) -> inputs.property(name, value).optional(true) }
    jvmArgumentProviders.add(CommandLineArgumentProvider { spiralProperties.mapNotNull { (name, value) -> value.orNull?.let { "-D$name=$it" } } })
    // The snapshot and accessibility tests are three classes each (shards). Gradle hands whole classes to its forks, round-robin
    // over up to three, JVMs of 2 GB (the root's heap): so the shards run side by side. -Pspiral.forks=1 for one JVM; the
    // accessibility dump appends to one file, so it gets one unless told otherwise. This block runs after the root's, so it
    // decides for this module only.
    maxParallelForks = providers.gradleProperty("spiral.forks").orNull?.toInt()
        ?: if (providers.gradleProperty("spiral.a11yDump").isPresent) 1 else 3
    // A preview draws into a folder of its own run, never into the committed references (preview.sh)
    val snapshotDir = providers.gradleProperty("spiral.snapshotDir").orNull
    if (snapshotDir != null) {
        inputs.property("spiral.snapshotDir", snapshotDir)
        doFirst { systemProperty("paparazzi.snapshot.dir", snapshotDir) }
    }
}

// A run draws only the previews it names, so upstream's pruning after a record would take every other approved reference for
// obsolete: Spiral's references go only by record.sh and tests/spiral-ui/recorded.txt. A preview keeps the record task out too.
tasks.matching { it.name == "pruneObsoleteSnapshots" }.configureEach { enabled = false }
if (providers.gradleProperty("spiral.snapshotDir").isPresent) {
    tasks.matching { it.name.startsWith("recordPaparazzi") }.configureEach { enabled = false }
}

dependencies {
    constraints.add("testImplementation", "com.google.guava:guava") {
        attributes {
            attribute(
                TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
                objects.named(TargetJvmEnvironment::class.java, TargetJvmEnvironment.STANDARD_JVM)
            )
        }
        because("LayoutLib needs Guava's -jre variant, as in :tests:uitests")
    }

    implementation(projects.appnav)
    implementation(projects.appicon.spiral)
    implementation(projects.libraries.spiralStrings)
    implementation(projects.features.enterprise.implSpiral)
    allLibrariesImpl()
    allServicesImpl(project)
    allFeaturesImpl(project)

    testCommonDependencies(libs, includeTestComposeView = true)
    testImplementation(projects.libraries.designsystem)
    testImplementation(libs.test.composable.preview.scanner)
}
