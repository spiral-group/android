/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import kotlinx.collections.immutable.ImmutableList

data class AgeClosedState(
    /** `null` once the app is open again: the root is on its way to the chats, and the screen draws what it drew last. */
    val reason: SpiralAgeClosedReason?,
    /** `null` until they are read, so that nothing is said of accounts too early. */
    val accounts: ImmutableList<ClosedAccount>?,
    /** The store is being asked. */
    val isChecking: Boolean,
    /** The store gave no answer to «Check again»: said as on the start screen, and the app stays closed. */
    val isAgeUnknown: Boolean,
    /** «Where this comes from». */
    val isSourceShown: Boolean,
    /** «Data and account», for a person whose age isn't known yet. */
    val areAccountsShown: Boolean,
    val showDeveloperSettings: Boolean,
    val eventSink: (AgeClosedEvent) -> Unit,
) {
    // Why the app is closed is said on its screen and nowhere else
    override fun toString() = "AgeClosedState"
}

data class ClosedAccount(
    val sessionId: SessionId,
    val name: String,
)

sealed interface AgeClosedEvent {
    /** «Check again», and «Share»: both ask the store now. */
    data object CheckAgain : AgeClosedEvent

    data object ClearError : AgeClosedEvent

    data object ShowSource : AgeClosedEvent
    data object HideSource : AgeClosedEvent
    data object ShowAccounts : AgeClosedEvent
    data object HideAccounts : AgeClosedEvent
}
