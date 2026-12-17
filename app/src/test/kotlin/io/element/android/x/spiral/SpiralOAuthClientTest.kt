/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.libraries.matrix.api.auth.OAuthConfig
import org.junit.Test

/**
 * MAS registers a client only if its uris are https and on one host. `SpiralServer` checks the redirect scheme.
 * Run with `-Dspiral.server=` to check another server than the dev stack.
 */
class SpiralOAuthClientTest {
    @Test
    fun `the uris of the client are those of iOS, on the host of the client uri`() {
        val brandUrl = "${SpiralEnvironment.BASE_URL}/brand"
        assertThat(OAuthConfig.CLIENT_URI).isEqualTo("$brandUrl/")
        assertThat(OAuthConfig.LOGO_URI).isEqualTo("$brandUrl/logo.png")
        assertThat(OAuthConfig.TOS_URI).isEqualTo("$brandUrl/terms")
        assertThat(OAuthConfig.POLICY_URI).isEqualTo("$brandUrl/privacy")
    }

    @Test
    fun `no client is registered by hand`() {
        assertThat(OAuthConfig.STATIC_REGISTRATIONS).isEmpty()
    }
}
