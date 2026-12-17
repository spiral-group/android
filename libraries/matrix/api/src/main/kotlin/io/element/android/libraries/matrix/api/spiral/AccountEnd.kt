/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

/** How an account ended elsewhere took its session with it (`MatrixClient.logoutAfter`). */
enum class AccountEnd {
    /** The end was confirmed: the session is gone, entry and all. */
    Confirmed,

    /** No confirmation came, but the account's credentials are gone with it: the session ends as the server's sign-out does. */
    CredentialsGone,
}
