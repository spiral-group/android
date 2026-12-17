/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.api

import io.element.android.libraries.spirallinks.InviteLookup

/** Asks the server about an invitation, without a session (W2, § 4.2). It never takes a seat. */
fun interface InviteLookupService {
    suspend fun lookup(token: String): InviteLookup
}
