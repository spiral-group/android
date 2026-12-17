/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

import extension.setupDependencyInjection
import extension.testCommonDependencies
import javax.inject.Inject

plugins {
    id("io.element.android-library")
    id("kotlin-parcelize")
}

android {
    namespace = "io.element.android.features.spiralpost.host"
    // The seccomp filter of `:posts` (W9 § 8, I1 fix B) is the one native file; its NDK is every module's (Versions.NDK_VERSION)
    buildFeatures {
        aidl = true
    }
    defaultConfig {
        ndk {
            // The app's ABIs (app/build.gradle.kts): no 32-bit x86, and arm64 alone in dev builds
            val isSpiralDev = providers.gradleProperty("spiral.dev").orNull.let { it != null && it != "false" }
            abiFilters += if (isSpiralDev) listOf("arm64-v8a") else listOf("armeabi-v7a", "arm64-v8a", "x86_64")
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }
    // The hostile corpus is iOS's (agent-x-ios UnitTests/Resources/SpiralAppAttackCorpus) plus I1b's Android attacks; it is read only by
    // the opt-in corpus run (SpiralPostsCorpusTest), from a folder named by -Pspiral.corpus=<dir>, and never ships
    providers.gradleProperty("spiral.corpus").orNull?.let { corpus ->
        sourceSets {
            named("androidTest") {
                assets.directories.add(corpus)
            }
        }
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

/**
 * The shell and its runtime as the posts host serves them (W9 § 8.1, `spiral-app-shell/android/README.md`): the sibling checkout's
 * `ios/Sources/dist` under `spiral-shell/`, and its `android/assets` (the page-world guards and Android's relay) as they are.
 */
abstract class SpiralShellAssets : DefaultTask() {
    @get:InputDirectory abstract val dist: DirectoryProperty

    @get:InputDirectory abstract val host: DirectoryProperty

    @get:OutputDirectory abstract val output: DirectoryProperty

    @get:Inject abstract val fs: FileSystemOperations

    @TaskAction fun copy() {
        fs.sync {
            from(dist) { into("spiral-shell") }
            from(host)
            into(output)
        }
    }
}

// `-Pspiral.shellRoot=<dir>` reads another checkout of spiral-app-shell (relative to this one or absolute)
val shellRoot: File = rootDir.resolve(providers.gradleProperty("spiral.shellRoot").orNull ?: "../spiral-app-shell")
if (!shellRoot.resolve("ios/Sources/dist/shell.html").isFile || !shellRoot.resolve("android/assets/spiral-shell/host/relay.js").isFile) {
    throw GradleException("Interactive posts need spiral-app-shell checked out beside this one (${shellRoot.normalize()}), or -Pspiral.shellRoot=<dir>.")
}
val spiralShellAssets = tasks.register<SpiralShellAssets>("spiralShellAssets") {
    dist.set(shellRoot.resolve("ios/Sources/dist"))
    host.set(shellRoot.resolve("android/assets"))
    output.set(layout.buildDirectory.dir("generated/spiralShellAssets"))
}
androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(spiralShellAssets, SpiralShellAssets::output)
    }
}

dependencies {
    api(projects.features.spiralpost.api)
    implementation(projects.libraries.core)
    implementation(projects.libraries.di)
    implementation(projects.libraries.spiralrules)
    implementation(libs.androidx.webkit)
    implementation(libs.coroutines.core)
    implementation(libs.serialization.json)

    testCommonDependencies(libs)
    testImplementation(projects.features.spiralpost.test)

    // The SDK's bridge answers the document, its policy and the shell's in every device test, as in the app
    androidTestImplementation(projects.libraries.matrix.impl)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.test.truth)
    androidTestImplementation(libs.coroutines.test)
}
