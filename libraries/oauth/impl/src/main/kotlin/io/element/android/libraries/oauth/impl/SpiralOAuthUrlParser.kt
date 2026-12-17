/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.oauth.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.auth.OAuthRedirectUrlProvider
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.api.OAuthCallback
import timber.log.Timber

/**
 * Upstream's looks for `code=` anywhere in what starts with the redirect URL, and drops every error but `access_denied` without a word.
 */
@ContributesBinding(AppScope::class, replaces = [DefaultOAuthUrlParser::class])
class SpiralOAuthUrlParser(
    private val oAuthRedirectUrlProvider: OAuthRedirectUrlProvider,
) : OAuthUrlParser {
    override fun parse(url: String): OAuthAction? {
        if (!isRedirectUrl(url)) return null
        val callback = OAuthCallback.of(url)
        return when {
            callback.error == "access_denied" -> OAuthAction.GoBack()
            // The SDK refuses another error, and the person is told
            callback.error != null || callback.isAuthorization -> OAuthAction.Success(url)
            else -> {
                Timber.w("Unsupported OAuth url")
                null
            }
        }
    }

    /** Exactly the redirect URL, with nothing but a query and a fragment after it. */
    private fun isRedirectUrl(url: String): Boolean {
        val redirectUrl = oAuthRedirectUrlProvider.provide()
        return url.startsWith(redirectUrl) && (url.length == redirectUrl.length || url[redirectUrl.length] in "?#")
    }
}
