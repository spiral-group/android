/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

import kotlinx.coroutines.flow.StateFlow

/**
 * The account's own number, as the platform has it (`GET /me/phone`). It belongs to the account, whichever phone it was added on, so it is
 * read again each time a screen that depends on it comes into view: another account may have taken it, a rotation of the server's key
 * removed it, or the person themselves on another device.
 */
interface OwnPhoneNumber {
    val state: StateFlow<OwnPhoneNumberState>

    /** False when the read failed: [state] stays as it was. */
    suspend fun refresh(): Boolean

    /** Whether people who have the number find the account by it. False when it wasn't changed, or it isn't known whether it was. */
    suspend fun setFindable(isFindable: Boolean): Boolean

    /** Removes the number for good. False when it wasn't removed, or it isn't known whether it was. */
    suspend fun remove(): Boolean
}

sealed interface OwnPhoneNumberState {
    /** Nothing was ever read. That says nothing about the server or the number: whatever depends on it isn't shown. */
    data object Unknown : OwnPhoneNumberState

    /** Phone numbers are off on this server, or not for this account: the whole feature is hidden. */
    data object Unavailable : OwnPhoneNumberState

    /**
     * @property hasNumber the account has a number.
     * @property mayLookUp the platform lets the account look its contacts up.
     * @property number null without a number, and until this process has read it: only the flags are kept between two.
     */
    data class Known(val hasNumber: Boolean, val mayLookUp: Boolean, val number: OwnNumber?) : OwnPhoneNumberState
}

/**
 * @property display the platform's mask, the calling code and the last two digits, shown as it is.
 * @property isFindable people who have the number find the account by it.
 * @property isConfirmedInTelegram false also for a way this build doesn't know: then none is named.
 */
data class OwnNumber(val display: String, val isFindable: Boolean, val isConfirmedInTelegram: Boolean) {
    override fun toString(): String = "OwnNumber(…)"
}
