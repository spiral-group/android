/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package extension

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpiralSdkReleaseGuardTest {
    private val abis = setOf("armeabi-v7a", "arm64-v8a", "x86_64")
    private val whole = abis.map { "lib/$it/libmatrix_sdk_ffi.so" }.toSet() + "lib/arm64-v8a/liblivekit.so"

    private fun sdk(version: String) = listOf("project :app", "org.matrix.rustcomponents:sdk-android:$version")

    @Test
    fun `a full cut ships`() {
        assertThat(wholeSdkProblems(sdk("26.12.17-spiral.15"), whole, abis)).isEmpty()
    }

    @Test
    fun `a cut for developing doesn't, whatever is in it`() {
        assertThat(wholeSdkProblems(sdk("26.12.17-spiral.15-dev"), whole, abis))
            .containsExactly("org.matrix.rustcomponents:sdk-android:26.12.17-spiral.15-dev is for developing")
    }

    @Test
    fun `an architecture without the library is named`() {
        val libraries = setOf("lib/arm64-v8a/libmatrix_sdk_ffi.so", "lib/x86_64/liblivekit.so")
        assertThat(wholeSdkProblems(sdk("26.12.17-spiral.15"), libraries, abis))
            .containsExactly("no libmatrix_sdk_ffi.so for armeabi-v7a", "no libmatrix_sdk_ffi.so for x86_64")
    }

    @Test
    fun `an SDK under another name would leave the check blind`() {
        assertThat(wholeSdkProblems(listOf("project :app"), whole, abis)).containsExactly("no org.matrix.rustcomponents:sdk-android:")
    }
}
