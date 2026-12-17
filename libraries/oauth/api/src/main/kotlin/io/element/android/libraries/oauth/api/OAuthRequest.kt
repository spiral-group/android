/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.oauth.api

/** The authorization request of this process: whether a callback has anything to answer. */
interface OAuthRequest {
    /** A page was opened, and nothing ended its request since. */
    val isWaiting: Boolean

    /** A sign-in was started and hasn't ended: from the tap, through the page, to the session. More than [isWaiting]. */
    val isInProgress: Boolean get() = isWaiting

    /** A callback came that answers nothing, while nobody is signed in: a new process lost the request, or the URL is a forgery. */
    fun onStrayCallback()
}
