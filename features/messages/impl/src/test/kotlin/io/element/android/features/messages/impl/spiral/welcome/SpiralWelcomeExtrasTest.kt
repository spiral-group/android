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
    @Test
    fun `a welcome that doesn't await its owner offers nothing, whatever the consent`() {
        for (consent in ReaderConsent.entries) {
            assertThat(SpiralWelcomeExtras.decide(needsStarters = false, consent = consent)).isEqualTo(SpiralWelcomeExtras.None)
        }
    }

    @Test
    fun `a failed read offers the starters, the assistant asks for consent itself`() {
        assertThat(SpiralWelcomeExtras.decide(needsStarters = true, consent = ReaderConsent.Failed)).isEqualTo(SpiralWelcomeExtras.Starters)
    }

    @Test
    fun `while the consent is read, nothing shows`() {
        assertThat(SpiralWelcomeExtras.decide(needsStarters = true, consent = ReaderConsent.Unknown)).isEqualTo(SpiralWelcomeExtras.None)
    }

    @Test
    fun `a grant offers the starters`() {
        assertThat(SpiralWelcomeExtras.decide(needsStarters = true, consent = ReaderConsent.Granted)).isEqualTo(SpiralWelcomeExtras.Starters)
    }

    @Test
    fun `no grant offers the way to allow AI`() {
        assertThat(SpiralWelcomeExtras.decide(needsStarters = true, consent = ReaderConsent.NotGranted)).isEqualTo(SpiralWelcomeExtras.AllowAi)
    }

    @Test
    fun `no platform offers nothing`() {
        assertThat(SpiralWelcomeExtras.decide(needsStarters = true, consent = ReaderConsent.NoPlatform)).isEqualTo(SpiralWelcomeExtras.None)
    }
}
