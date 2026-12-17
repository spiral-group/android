/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import android.net.Uri
import io.element.android.libraries.matrix.api.auth.OAuthDetails

/**
 * Tells the identity pages what the person wants, which the prompt does not: it is `consent` for both (MAS's `create` is broken,
 * matrix-authentication-service#3429). MAS hands exactly these two parameters on. The query the SDK made stays as it is, encoding
 * included. An invitation takes a seat, and a sign-in has none to take.
 */
internal fun OAuthDetails.withStartParameters(flow: StartFlow?, inviteToken: String?): OAuthDetails {
    if (flow != StartFlow.Register) return this
    val builder = Uri.parse(url).buildUpon()
    if (inviteToken != null) builder.appendQueryParameter("spiral_invite", inviteToken)
    builder.appendQueryParameter("spiral_flow", "register")
    return OAuthDetails(builder.build().toString())
}
