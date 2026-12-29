/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.test

import io.element.android.libraries.spiralcontacts.api.OwnNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import kotlinx.coroutines.flow.MutableStateFlow

/** [refreshResult], [setFindableResult] and [removeResult] change [state] themselves, as the platform's answers do. */
class FakeOwnPhoneNumber(
    initial: OwnPhoneNumberState = OwnPhoneNumberState.Unknown,
    var refreshResult: suspend FakeOwnPhoneNumber.() -> Boolean = { true },
    var setFindableResult: suspend FakeOwnPhoneNumber.(Boolean) -> Boolean = { true },
    var removeResult: suspend FakeOwnPhoneNumber.() -> Boolean = { true },
) : OwnPhoneNumber {
    override val state = MutableStateFlow(initial)
    var refreshes = 0
        private set

    override suspend fun refresh(): Boolean {
        refreshes++
        return refreshResult()
    }

    override suspend fun setFindable(isFindable: Boolean): Boolean = setFindableResult(isFindable)

    override suspend fun remove(): Boolean = removeResult()
}

fun anOwnNumber(display: String = "+380 ••••••• 67", isFindable: Boolean = true, isConfirmedInTelegram: Boolean = true) =
    OwnNumber(display, isFindable, isConfirmedInTelegram)

/** An account with a number of its own, which may look up. */
fun aKnownNumber(number: OwnNumber? = anOwnNumber()) = OwnPhoneNumberState.Known(hasNumber = true, mayLookUp = true, number = number)

/** An account without a number, on a server that has the feature. */
fun noNumber() = OwnPhoneNumberState.Known(hasNumber = false, mayLookUp = false, number = null)
