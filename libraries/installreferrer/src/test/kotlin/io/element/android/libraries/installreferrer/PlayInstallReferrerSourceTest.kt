/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.installreferrer

import android.os.Bundle
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerClient.InstallReferrerResponse
import com.android.installreferrer.api.InstallReferrerStateListener
import com.android.installreferrer.api.ReferrerDetails
import com.google.common.truth.Truth.assertThat
import io.element.android.features.links.api.ReferrerResult
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** W2, § 11 rules 1 and 3: one call to Play, and the connection closed after it. */
class PlayInstallReferrerSourceTest : RobolectricTest() {
    private fun source(client: FakeInstallReferrerClient) = PlayInstallReferrerSource({ client }, { null })

    @Test
    fun `Play's answer is read and the connection closed`() = runTest {
        val client = FakeInstallReferrerClient { it.onInstallReferrerSetupFinished(InstallReferrerResponse.OK) }
        assertThat(source(client).read()).isEqualTo(ReferrerResult.Play("spiral_invite=Qz8Hf72Kd91", 100))
        assertThat(client.connections).isEqualTo(1)
        assertThat(client.ends).isEqualTo(1)
    }

    @Test
    fun `a refusal or a lost service closes the connection too`() = runTest {
        val unsupported = FakeInstallReferrerClient { it.onInstallReferrerSetupFinished(InstallReferrerResponse.FEATURE_NOT_SUPPORTED) }
        assertThat(source(unsupported).read()).isEqualTo(ReferrerResult.NotSupported)
        assertThat(unsupported.ends).isEqualTo(1)
        val lost = FakeInstallReferrerClient { it.onInstallReferrerServiceDisconnected() }
        assertThat(source(lost).read()).isEqualTo(ReferrerResult.TransientFailure)
        assertThat(lost.ends).isEqualTo(1)
    }

    @Test
    fun `no answer in ten seconds gives up and closes the connection`() = runTest {
        val silent = FakeInstallReferrerClient(answer = null)
        assertThat(withTimeoutOrNull(10.seconds) { source(silent).read() }).isNull()
        assertThat(silent.ends).isEqualTo(1)
    }
}

/** Answers as [answer] says, or never. */
internal class FakeInstallReferrerClient(private val answer: ((InstallReferrerStateListener) -> Unit)?) : InstallReferrerClient() {
    var connections = 0
    var ends = 0
    override fun isReady() = connections > ends

    override fun startConnection(listener: InstallReferrerStateListener) {
        connections++
        answer?.invoke(listener)
    }

    override fun endConnection() {
        ends++
    }

    override fun getInstallReferrer() = ReferrerDetails(
        Bundle().apply {
            putString("install_referrer", "spiral_invite=Qz8Hf72Kd91")
            putLong("referrer_click_timestamp_seconds", 100)
        }
    )
}
