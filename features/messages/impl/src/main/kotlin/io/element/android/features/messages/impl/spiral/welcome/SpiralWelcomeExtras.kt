/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.welcome

import io.element.android.features.messages.impl.spiral.notice.ReaderConsent

/** What the assistant's welcome offers under its hello (W3 § 10.5, iOS `SpiralWelcomeExtras`). A display rule: it stays here. */
enum class SpiralWelcomeExtras {
    /** Just the hello: not the person's own assistant, the person has written, the consent is being read, or there is no platform. */
    None,
    Starters,

    /** The person hasn't allowed third-party AI: a starter would only bounce. */
    AllowAi;

    companion object {
        /** A read that failed still offers the starters: the assistant answers one without consent with the notice that asks for it. */
        fun decide(needsStarters: Boolean, consent: ReaderConsent): SpiralWelcomeExtras = when {
            !needsStarters -> None
            else -> when (consent) {
                ReaderConsent.Unknown, ReaderConsent.NoPlatform -> None
                ReaderConsent.Failed, ReaderConsent.Granted -> Starters
                ReaderConsent.NotGranted -> AllowAi
            }
        }
    }
}
