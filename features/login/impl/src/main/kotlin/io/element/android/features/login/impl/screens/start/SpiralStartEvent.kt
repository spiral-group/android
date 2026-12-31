/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

sealed interface SpiralStartEvent {
    data object CreateAccount : SpiralStartEvent
    data object SignIn : SpiralStartEvent

    /** The page is being opened. */
    data object WebOpened : SpiralStartEvent

    /** The screen is in front again, and a callback would have come by now. */
    data object Resumed : SpiralStartEvent

    /** The screen goes, and not behind the page. */
    data object Left : SpiralStartEvent
    data object ClearError : SpiralStartEvent

    /** The tapped button again, after the server gave no answer. */
    data object TryAgain : SpiralStartEvent

    /** Create account again, after the store couldn't say the person's age. */
    data object TryAgeCheckAgain : SpiralStartEvent

    /** The offered invitation replaces the current one. */
    data object OpenOfferedInvite : SpiralStartEvent

    /** The person keeps what they have. */
    data object KeepCurrentInvite : SpiralStartEvent
}
