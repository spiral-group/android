/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import android.net.Uri
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.auth.OAuthDetails
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class StartAuthorizationUrlTest : RobolectricTest() {
    private val sdkUrl = "https://auth.example/authorize?client_id=01&redirect_uri=md.spiral.dev%3A%2F&scope=a%20b+c%3A*" +
        "&state=s%2Bt&code_challenge=x-_~&prompt=consent"

    @Test
    fun `create account says so`() {
        assertThat(OAuthDetails(sdkUrl).withStartParameters(StartFlow.Register, inviteToken = null).url)
            .isEqualTo("$sdkUrl&spiral_flow=register")
    }

    @Test
    fun `create account brings the invitation`() {
        assertThat(OAuthDetails(sdkUrl).withStartParameters(StartFlow.Register, inviteToken = "Qz8Hf72Kd91").url)
            .isEqualTo("$sdkUrl&spiral_invite=Qz8Hf72Kd91&spiral_flow=register")
    }

    @Test
    fun `a token can add no parameter of its own`() {
        val url = OAuthDetails(sdkUrl).withStartParameters(StartFlow.Register, inviteToken = "a&spiral_flow=b#c").url
        assertThat(url).startsWith(sdkUrl)
        val uri = Uri.parse(url)
        assertThat(uri.getQueryParameter("spiral_invite")).isEqualTo("a&spiral_flow=b#c")
        assertThat(uri.getQueryParameters("spiral_flow")).containsExactly("register")
        assertThat(uri.fragment).isNull()
    }

    @Test
    fun `sign in leaves the url as it is, with and without an invitation`() {
        listOf(StartFlow.SignIn, null).forEach { flow ->
            assertThat(OAuthDetails(sdkUrl).withStartParameters(flow, inviteToken = null).url).isEqualTo(sdkUrl)
            assertThat(OAuthDetails(sdkUrl).withStartParameters(flow, inviteToken = "Qz8Hf72Kd91").url).isEqualTo(sdkUrl)
        }
    }
}
