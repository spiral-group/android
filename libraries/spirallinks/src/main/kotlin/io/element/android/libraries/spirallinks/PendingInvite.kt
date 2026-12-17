/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

/**
 * The invitation the app remembers until a session starts. At most one, for the whole app.
 */
data class PendingInvite(
    val token: String,
    val inviterDisplayName: String? = null,
    val inviterUserId: String? = null,
) {
    // The token takes a seat: never in a log line or a crash report.
    override fun toString() = "PendingInvite(<redacted>)"

    companion object {
        /** After a link with [token] was opened: the same token keeps the inviter already known. */
        fun afterLink(stored: PendingInvite?, token: String): PendingInvite = stored?.takeIf { it.token == token } ?: PendingInvite(token)

        /** After the server answered about [askedToken]. An answer for a token replaced meanwhile changes nothing. */
        fun afterLookup(stored: PendingInvite?, askedToken: String, lookup: InviteLookup): PendingInvite? = when {
            stored?.token != askedToken -> stored
            lookup is InviteLookup.Valid -> PendingInvite(askedToken, lookup.inviter?.displayName, lookup.inviter?.userId)
            lookup is InviteLookup.Dead -> null
            // It couldn't be checked: the identity page decides.
            else -> stored
        }
    }
}
