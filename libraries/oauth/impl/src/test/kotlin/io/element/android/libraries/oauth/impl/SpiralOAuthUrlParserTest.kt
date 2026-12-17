/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.oauth.impl

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.test.auth.FAKE_REDIRECT_URL
import io.element.android.libraries.matrix.test.auth.FakeOAuthRedirectUrlProvider
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.api.OAuthCallback
import org.junit.Test

class SpiralOAuthUrlParserTest {
    private val parser = SpiralOAuthUrlParser(FakeOAuthRedirectUrlProvider())

    @Test
    fun `what is not the redirect url is not a callback`() {
        listOf(
            "",
            "https://matrix.org",
            "https://spiral.md/oidc/login?code=a&state=b",
            "md.other:/?code=a&state=b",
            "x$FAKE_REDIRECT_URL?code=a&state=b",
            "${FAKE_REDIRECT_URL}path?code=a&state=b",
            "$FAKE_REDIRECT_URL/evil.example?code=a&state=b",
            "${FAKE_REDIRECT_URL}code=a&state=b",
        ).forEach { url ->
            assertWithMessage(url).that(parser.parse(url)).isNull()
        }
    }

    @Test
    fun `a refusal goes back, whatever else is there`() {
        listOf(
            "$FAKE_REDIRECT_URL?error=access_denied&state=b",
            "$FAKE_REDIRECT_URL?state=b&error=access_denied",
            "$FAKE_REDIRECT_URL#error=access_denied&state=b",
            "$FAKE_REDIRECT_URL?error=access_denied&code=a&state=b",
            "$FAKE_REDIRECT_URL?state=b#error=access_denied",
        ).forEach { url ->
            assertWithMessage(url).that(parser.parse(url)).isEqualTo(OAuthAction.GoBack())
        }
    }

    @Test
    fun `another error is for the SDK to refuse`() {
        listOf(
            "$FAKE_REDIRECT_URL?error=server_error&state=b",
            "$FAKE_REDIRECT_URL#error=invalid_request",
            "$FAKE_REDIRECT_URL?error=server_error&error_description=access_denied",
            "$FAKE_REDIRECT_URL?error=server_error&code=a&state=b",
        ).forEach { url ->
            assertWithMessage(url).that(parser.parse(url)).isEqualTo(OAuthAction.Success(url))
            assertWithMessage(url).that(OAuthCallback.of(url).error).isNotNull()
            assertWithMessage(url).that(OAuthCallback.of(url).isAuthorization).isFalse()
        }
    }

    @Test
    fun `a code with its state is a success`() {
        listOf(
            "$FAKE_REDIRECT_URL?code=a&state=b",
            "$FAKE_REDIRECT_URL?state=b&code=a",
            "$FAKE_REDIRECT_URL#code=a&state=b",
            "$FAKE_REDIRECT_URL?code=a%3D%26&state=b%",
        ).forEach { url ->
            assertWithMessage(url).that(parser.parse(url)).isEqualTo(OAuthAction.Success(url))
            assertWithMessage(url).that(OAuthCallback.of(url).isAuthorization).isTrue()
            assertWithMessage(url).that(OAuthCallback.of(url).error).isNull()
        }
    }

    @Test
    fun `a callback with neither is nothing`() {
        listOf(
            FAKE_REDIRECT_URL,
            "$FAKE_REDIRECT_URL?",
            "$FAKE_REDIRECT_URL#",
            "$FAKE_REDIRECT_URL?state=b",
            "$FAKE_REDIRECT_URL?code=a",
            "$FAKE_REDIRECT_URL?code=&state=b",
            "$FAKE_REDIRECT_URL?error=&state=b",
            "$FAKE_REDIRECT_URL?error_code=7&state=b",
            "$FAKE_REDIRECT_URL?barcode=a&state=b",
            "$FAKE_REDIRECT_URL?goat=error%3Daccess_denied&state=b",
            "$FAKE_REDIRECT_URL?state=code=a",
        ).forEach { url ->
            assertWithMessage(url).that(parser.parse(url)).isNull()
        }
    }

    @Test
    fun `nothing of a callback is in a log`() {
        assertThat(OAuthCallback.of("$FAKE_REDIRECT_URL?code=secret&state=b").toString()).doesNotContain("secret")
    }
}
