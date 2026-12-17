/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package extension

import config.SpiralServer
import org.gradle.api.GradleException
import org.gradle.api.Project

/** Whether Spiral builds this build type at all. Upstream's nightly has a key and a distribution of Element's. */
fun isSpiralBuildType(buildType: String?): Boolean = buildType != "nightly"

/** Whether a build type is made for this server: A15's benchmark build is debug-signed, so it is made for the dev stack only. */
fun isBuiltForServer(buildType: String?, server: SpiralServer): Boolean = buildType != "benchmark" || server == SpiralServer.DEV

/**
 * Whether a build has to be signed with the upload key: every one that is not a debug build, unless it talks to the dev stack
 * only.
 */
fun needsUploadKey(buildType: String?, server: SpiralServer): Boolean = buildType != "debug" && server != SpiralServer.DEV

/**
 * Makes the packaging of a variant (APK and bundle) fail, for one that [needsUploadKey] and has none: an unsigned or a
 * debug-signed release must not come out of a build that looks like it worked.
 *
 * @param variantName the variant, starting with a capital letter.
 */
fun Project.failPackagingWithoutUploadKey(variantName: String) {
    val message = "$variantName talks to a real server and has no upload key to be signed with. " +
        "Set SPIRAL_ANDROID_UPLOAD_STOREFILE, SPIRAL_ANDROID_UPLOAD_STOREPASSWORD, SPIRAL_ANDROID_UPLOAD_KEYID and SPIRAL_ANDROID_UPLOAD_KEYPASSWORD."
    val taskNames = setOf("package$variantName", "package${variantName}Bundle", "package${variantName}UniversalApk")
    // A task of its own, so that it fails before the long ones.
    val checkTask = tasks.register("checkUploadKey$variantName") {
        doLast { throw GradleException(message) }
    }
    tasks.named { it in taskNames }.configureEach {
        dependsOn(checkTask)
    }
}
