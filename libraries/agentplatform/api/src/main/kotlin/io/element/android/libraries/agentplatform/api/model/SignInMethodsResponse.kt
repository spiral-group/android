/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How the caller can sign in (the app's account settings).
 *
 * Written by hand: Google's two fields are optional here, as a server without Sign in with Google leaves them out; Google is then unknown,
 * and the answer about the phrase and Apple still counts (google-sign-in § 7).
 */
@Serializable
data class SignInMethodsResponse(
    /** The account has an active sign-in phrase. */
    val phrase: Boolean,
    /** The account has an Apple ID attached. */
    val apple: Boolean,
    /** Sign in with Apple is configured on this server: the app may offer «Add Sign in with Apple» (`POST /me/apple-link`). */
    @SerialName("apple_available")
    val appleAvailable: Boolean,
    /** The account has a Google account attached; null when the server didn't say. */
    val google: Boolean? = null,
    /** Sign in with Google is configured on this server: the app may offer «Add Sign in with Google» (`POST /me/google-link`). */
    @SerialName("google_available")
    val googleAvailable: Boolean? = null,
)
