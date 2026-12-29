/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult

/**
 * Matches the phone book against Spiral for the signed-in account, by Rust's rules (`SpiralPhoneLookupRules`), and keeps the result in
 * [ContactMatchStore], which the list observes.
 */
interface ContactMatcher {
    /**
     * One round, one at a time. Whether anything is asked is Rust's to say, by [reason] and what it kept of the rounds before; for
     * [PhoneLookupReason.BookChanged] nothing ever is. The profiles it names are then read, after it returned: whoever is gone goes from the
     * store.
     */
    suspend fun refresh(reason: PhoneLookupReason): MatchRefresh
}

sealed interface MatchRefresh {
    /** The round ended, and the store holds what it said. */
    data class Ended(val result: PhoneLookupResult) : MatchRefresh

    /** The store could not be written, or was cleared meanwhile (a sign-out). */
    data object NotStored : MatchRefresh
}
