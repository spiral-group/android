/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package extension

import com.google.common.truth.Truth.assertThat
import config.SpiralServer
import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

class SpiralReleaseSigningTest {
    @Test
    fun `every build type but debug needs the upload key, unless it is for the dev stack`() {
        listOf(SpiralServer.PROD, SpiralServer.STAGING).forEach { server ->
            assertThat(needsUploadKey("release", server)).isTrue()
            assertThat(needsUploadKey("nightly", server)).isTrue()
            assertThat(needsUploadKey("benchmark", server)).isTrue()
            assertThat(needsUploadKey(null, server)).isTrue()
            assertThat(needsUploadKey("debug", server)).isFalse()
        }
        assertThat(needsUploadKey("release", SpiralServer.DEV)).isFalse()
    }

    @Test
    fun `nightly is not built, debug and release are`() {
        assertThat(isSpiralBuildType("nightly")).isFalse()
        assertThat(isSpiralBuildType("debug")).isTrue()
        assertThat(isSpiralBuildType("release")).isTrue()
    }

    @Test
    fun `the benchmark build is made for the dev stack only, every other build type for each server`() {
        assertThat(isBuiltForServer("benchmark", SpiralServer.DEV)).isTrue()
        assertThat(isBuiltForServer("benchmark", SpiralServer.STAGING)).isFalse()
        assertThat(isBuiltForServer("benchmark", SpiralServer.PROD)).isFalse()
        SpiralServer.entries.forEach { server ->
            assertThat(isBuiltForServer("debug", server)).isTrue()
            assertThat(isBuiltForServer("release", server)).isTrue()
        }
    }

    @Test
    fun `the app uses the three rules, and no signing key but the public debug one is committed`() {
        val script = File("../app/build.gradle.kts").readText()
        assertThat(script).contains("if (!isSpiralBuildType(variant.buildType)) variant.enable = false")
        assertThat(script).contains("if (!isBuiltForServer(variant.buildType, SpiralServer.current)) variant.enable = false")
        assertThat(script).contains("needsUploadKey(variant.buildType, SpiralServer.current)")
        assertThat(File("../app/signature").list()).asList().containsExactly("debug.keystore")
    }

    @Test
    fun `the APK and the bundle of the variant depend on a check that fails, other variants do not`() {
        val project = ProjectBuilder.builder().build()
        val guarded = listOf("packageGplayRelease", "packageGplayReleaseBundle", "packageGplayReleaseUniversalApk").map { project.tasks.register(it).get() }
        val others = listOf("packageGplayDebug", "packageGplayReleaseResources", "testGplayReleaseUnitTest").map { project.tasks.register(it).get() }
        project.failPackagingWithoutUploadKey("GplayRelease")

        val check = project.tasks.getByName("checkUploadKeyGplayRelease")
        guarded.forEach { assertThat(it.taskDependencies.getDependencies(it)).containsExactly(check) }
        others.forEach { assertThat(it.taskDependencies.getDependencies(it)).isEmpty() }
        val error = assertThrows(GradleException::class.java) { check.actions.forEach { it.execute(check) } }
        assertThat(error).hasMessageThat().contains("SPIRAL_ANDROID_UPLOAD_STOREFILE")
    }
}
