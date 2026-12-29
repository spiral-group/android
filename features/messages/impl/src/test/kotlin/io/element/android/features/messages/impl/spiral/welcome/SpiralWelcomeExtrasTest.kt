/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.welcome

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.notice.ReaderConsent
import org.junit.Test

/** W3 § 10.5, iOS `SpiralWelcomeExtras.decide`: what the welcome offers under its hello. */
class SpiralWelcomeExtrasTest {
    private fun decide(isOwnAssistant: Boolean = true, isUnanswered: Boolean = true, consent: ReaderConsent) =
        SpiralWelcomeExtras.decide(isOwnAssistant, isUnanswered, consent)

    @Test
    fun `an assistant that isn't the person's own offers nothing, whatever the consent`() {
        for (consent in ReaderConsent.entries) {
            assertThat(decide(isOwnAssistant = false, consent = consent)).isEqualTo(SpiralWelcomeExtras.None)
        }
    }

    @Test
    fun `once the person has written only the way to allow AI is left, while it isn't allowed`() {
        for (consent in ReaderConsent.entries) {
            val expected = if (consent == ReaderConsent.NotGranted) SpiralWelcomeExtras.AllowAi else SpiralWelcomeExtras.None
            assertThat(decide(isUnanswered = false, consent = consent)).isEqualTo(expected)
        }
    }

    @Test
    fun `a failed read offers the starters, the assistant asks for consent itself`() {
        assertThat(decide(consent = ReaderConsent.Failed)).isEqualTo(SpiralWelcomeExtras.Starters)
    }

    @Test
    fun `while the consent is read, nothing shows`() {
        assertThat(decide(consent = ReaderConsent.Unknown)).isEqualTo(SpiralWelcomeExtras.None)
    }

    @Test
    fun `a grant offers the starters`() {
        assertThat(decide(consent = ReaderConsent.Granted)).isEqualTo(SpiralWelcomeExtras.Starters)
    }

    @Test
    fun `no grant offers the way to allow AI`() {
        assertThat(decide(consent = ReaderConsent.NotGranted)).isEqualTo(SpiralWelcomeExtras.AllowAi)
    }

    @Test
    fun `no platform offers nothing`() {
        assertThat(decide(consent = ReaderConsent.NoPlatform)).isEqualTo(SpiralWelcomeExtras.None)
    }
}
