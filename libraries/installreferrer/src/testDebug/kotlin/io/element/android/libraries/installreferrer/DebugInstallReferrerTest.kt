/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.installreferrer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.android.installreferrer.api.InstallReferrerClient.InstallReferrerResponse
import com.google.common.truth.Truth.assertThat
import io.element.android.features.links.api.ReferrerResult
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File

/** A debug build's stand-in for Play, which gives no referrer to an app it didn't install. */
class DebugInstallReferrerTest : RobolectricTest() {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val file get() = File(context.filesDir, "spiral-debug-install-referrer")
    private val client = FakeInstallReferrerClient { it.onInstallReferrerSetupFinished(InstallReferrerResponse.FEATURE_NOT_SUPPORTED) }
    private val source = PlayInstallReferrerSource({ client }, { debugInstallReferrer(context) })

    @Test
    fun `the stand-in is read once and deleted, then Play is asked`() = runTest {
        file.writeText("spiral_invite=Qz8Hf72Kd91\n")
        assertThat(source.read()).isEqualTo(ReferrerResult.Play("spiral_invite=Qz8Hf72Kd91", 0))
        assertThat(file.exists()).isFalse()
        assertThat(client.connections).isEqualTo(0)
        assertThat(source.read()).isEqualTo(ReferrerResult.NotSupported)
        assertThat(client.connections).isEqualTo(1)
    }

    @Test
    fun `without the stand-in's file, Play answers`() = runTest {
        file.delete()
        assertThat(source.read()).isEqualTo(ReferrerResult.NotSupported)
        assertThat(client.connections).isEqualTo(1)
        assertThat(client.ends).isEqualTo(1)
    }
}
