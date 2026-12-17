/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.logout.api

/**
 * Something a sign-out the person asked for finishes first, while the session can still reach its servers: the presence goes
 * offline, the push device is removed, the platform's stream stops (A16-A17-A20 § 2.3). Contributed into the session's set of them.
 *
 * Not run when the server ended the session, as there is no token left to do it with. A step that fails or takes too long doesn't
 * hold the sign-out up.
 */
fun interface BeforeSignOut {
    suspend fun run()

    /** The server refused the sign-out and the person stays: undo what [run] holds back. */
    fun onSignOutRefused() = Unit
}

/** Runs the session's [BeforeSignOut]s, together, before any sign-out the person asked for: the sign-out pages and Delete account. */
fun interface BeforeSignOutSteps {
    suspend fun runAll()

    /** After [runAll], when the server refused the sign-out and the session stays. */
    fun onSignOutRefused() = Unit
}

/**
 * A sign-out the person asked for: the steps first, then [signOut]; if either fails or is cancelled, the session stays (the sign-out
 * itself is never cancelled once the server is asked) and the steps are told so. The failure goes on to the caller.
 */
suspend fun BeforeSignOutSteps.around(signOut: suspend () -> Unit) {
    try {
        runAll()
        signOut()
    } catch (failure: Exception) {
        // A cancellation too: a screen recreated or closed in the steps' window
        onSignOutRefused()
        throw failure
    }
}
