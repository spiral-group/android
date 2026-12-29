/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.api

/** The page that confirms a phone number has come back to the app, finished or cancelled (ADR-0100 § 1): it isn't needed any more, and closes. */
fun interface PhonePageReturns {
    /** @param userId whose page it is: a link that names none this phone asked for closes nothing, as anybody can make one. */
    fun onReturned(userId: String)
}
