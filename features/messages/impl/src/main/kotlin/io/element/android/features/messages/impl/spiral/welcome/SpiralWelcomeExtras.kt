/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.welcome

import io.element.android.features.messages.impl.spiral.notice.ReaderConsent

/** What the assistant's welcome offers under its hello (W3 § 10.5, iOS `SpiralWelcomeExtras`). A display rule: it stays here. */
enum class SpiralWelcomeExtras {
    /** Just the hello: not the person's own assistant, the consent is being read, there is no platform, or AI is allowed and the person has written. */
    None,
    Starters,

    /**
     * The person hasn't allowed third-party AI: a starter would only bounce. It stays after they have written: their own assistant doesn't answer
     * then, and nothing else in the chat says why.
     */
    AllowAi;

    companion object {
        /** A read that failed says nothing of the consent: the starters show, as for a grant. */
        fun decide(isOwnAssistant: Boolean, isUnanswered: Boolean, consent: ReaderConsent): SpiralWelcomeExtras = when {
            !isOwnAssistant -> None
            consent == ReaderConsent.NotGranted -> AllowAi
            !isUnanswered -> None
            else -> when (consent) {
                ReaderConsent.Failed, ReaderConsent.Granted -> Starters
                ReaderConsent.Unknown, ReaderConsent.NoPlatform, ReaderConsent.NotGranted -> None
            }
        }
    }
}
