/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.oauth.api

import java.net.URLDecoder

/**
 * What the authentication server says in the URL it returns to, in the query or in the fragment. A parameter is read by its name: the
 * name of one can be a part of another's, as `code` is of `error_code`. The URL is a secret and is never logged.
 */
class OAuthCallback private constructor(
    private val parameters: Map<String, String>,
) {
    /** The error it returns with, such as `access_denied`. */
    val error: String? get() = parameters["error"]

    /** Whether it has what a session is made from. */
    val isAuthorization: Boolean get() = error == null && "code" in parameters && "state" in parameters

    // No parameter is for a log
    override fun toString() = "OAuthCallback(<redacted>)"

    companion object {
        fun of(url: String): OAuthCallback {
            val fragment = url.substringAfter('#', missingDelimiterValue = "")
            val query = url.substringBefore('#').substringAfter('?', missingDelimiterValue = "")
            return OAuthCallback(parse(fragment) + parse(query))
        }

        /** The parameters that have a value. */
        private fun parse(text: String): Map<String, String> = text.split('&')
            .filter { it.substringAfter('=', missingDelimiterValue = "").isNotEmpty() }
            .associate { it.substringBefore('=').decoded() to it.substringAfter('=').decoded() }

        private fun String.decoded(): String = try {
            URLDecoder.decode(this, "UTF-8")
        } catch (_: IllegalArgumentException) {
            this
        }
    }
}
