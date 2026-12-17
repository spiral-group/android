/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.installreferrer

import android.os.RemoteException
import com.android.installreferrer.api.InstallReferrerClient.InstallReferrerResponse
import com.android.installreferrer.api.ReferrerDetails
import com.google.common.truth.Truth.assertThat
import io.element.android.features.links.api.ReferrerResult
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** W2, § 11 rules 3 and 5: what Play's answer means. */
class ReferrerResultTest : RobolectricTest() {
    private fun details(
        referrer: String? = "spiral_invite=Qz8Hf72Kd91",
        click: Long = 0,
        clickServer: Long = 0,
        begin: Long = 0,
        beginServer: Long = 0,
    ) = ReferrerDetails(
        android.os.Bundle().apply {
            putString("install_referrer", referrer)
            putLong("referrer_click_timestamp_seconds", click)
            putLong("referrer_click_timestamp_server_seconds", clickServer)
            putLong("install_begin_timestamp_seconds", begin)
            putLong("install_begin_timestamp_server_seconds", beginServer)
        }
    )

    @Test
    fun `an answer gives the referrer and the time of the tap`() {
        assertThat(referrerResult(InstallReferrerResponse.OK) { details(click = 100, begin = 200) })
            .isEqualTo(ReferrerResult.Play("spiral_invite=Qz8Hf72Kd91", 100))
    }

    @Test
    fun `the server's time wins over the phone's, the tap over the install`() {
        assertThat(referrerResult(InstallReferrerResponse.OK) { details(click = 100, clickServer = 90, begin = 200, beginServer = 190) })
            .isEqualTo(ReferrerResult.Play("spiral_invite=Qz8Hf72Kd91", 90))
        assertThat(referrerResult(InstallReferrerResponse.OK) { details(begin = 200) })
            .isEqualTo(ReferrerResult.Play("spiral_invite=Qz8Hf72Kd91", 200))
        assertThat(referrerResult(InstallReferrerResponse.OK) { details(referrer = null) })
            .isEqualTo(ReferrerResult.Play("", 0))
    }

    @Test
    fun `no support, a developer error and a code nobody named are final`() {
        for (code in listOf(InstallReferrerResponse.FEATURE_NOT_SUPPORTED, InstallReferrerResponse.DEVELOPER_ERROR, 42, -42)) {
            assertThat(referrerResult(code) { error("not asked") }).isEqualTo(ReferrerResult.NotSupported)
        }
    }

    @Test
    fun `a busy or lost service, or a failed read, is asked again later`() {
        for (code in listOf(InstallReferrerResponse.SERVICE_UNAVAILABLE, InstallReferrerResponse.SERVICE_DISCONNECTED)) {
            assertThat(referrerResult(code) { error("not asked") }).isEqualTo(ReferrerResult.TransientFailure)
        }
        assertThat(referrerResult(InstallReferrerResponse.OK) { throw RemoteException() }).isEqualTo(ReferrerResult.TransientFailure)
    }
}
