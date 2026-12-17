/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.api

/**
 * Where the identity page comes back to the app (A16-5, W10 § 8.2): `spiral://phrase-changed?result=…&nonce=…`,
 * `spiral://apple-linked?result=…&nonce=…` and `spiral://google-linked?result=…&nonce=…`. Any app or page can send such a URL,
 * so it changes no data: it only ends the flow that is open, only the flow it names, and only with that flow's nonce.
 */
fun interface IdentityPageReturns {
    /** True when [uri] was the open flow's return and is consumed; false when it isn't one, and it then does nothing. */
    fun offer(uri: String): Boolean
}
