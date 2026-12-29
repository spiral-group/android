/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import io.element.android.features.aiconsent.api.AiConsentRequirement
import io.element.android.libraries.matrix.api.verification.SessionVerifiedStatus

/** The pages of the first run, in their order (A12-A14 § 6.1). */
internal enum class SpiralFtueStep {
    /** Spiral's logo, while what decides the next page isn't known yet. */
    Waiting,
    IdentityConfirmation,
    AiConsent,
    Notifications,
    LockScreenSetup,
}

/** Whether this device's identity has to be confirmed, while the session reports itself not verified. */
internal enum class IdentityGate {
    /** Not known yet: a new account reports «not verified» for about a second, which mustn't flash the page. */
    Undecided,
    Confirmable,

    /** The session reported itself verified. */
    Trusted,
}

internal data class SpiralFtueInputs(
    /** A first run is going on (signed in during this process, or a page was shown), and not for longer than its bound. */
    val holdsForConsent: Boolean,
    val verification: SessionVerifiedStatus,
    val identity: IdentityGate,
    /** The person is inside one of the ways to confirm, which ends with its own «confirmed» page. */
    val hasOwnConfirmationOpen: Boolean,
    val consent: AiConsentRequirement,
    val asksNotifications: Boolean,
    val asksLockScreen: Boolean,
)

/** The page to show, `null` when there is none. The first row that holds decides. */
internal fun SpiralFtueInputs.nextStep(): SpiralFtueStep? = when {
    // Whatever is read meanwhile, the page the person confirms on isn't closed under them: the status and the gate made from it arrive one
    // after the other, and «verified» itself comes while the recovery still fetches the backup's key, which closing the page would cut
    hasOwnConfirmationOpen -> SpiralFtueStep.IdentityConfirmation
    verification == SessionVerifiedStatus.Unknown -> SpiralFtueStep.Waiting
    // «Trusted» with «not verified» comes for a moment only, before the status that made it: it waits too
    verification == SessionVerifiedStatus.NotVerified && identity != IdentityGate.Confirmable -> SpiralFtueStep.Waiting
    verification == SessionVerifiedStatus.NotVerified -> SpiralFtueStep.IdentityConfirmation
    consent == AiConsentRequirement.Unknown && holdsForConsent -> SpiralFtueStep.Waiting
    consent == AiConsentRequirement.Required -> SpiralFtueStep.AiConsent
    asksNotifications -> SpiralFtueStep.Notifications
    asksLockScreen -> SpiralFtueStep.LockScreenSetup
    else -> null
}
