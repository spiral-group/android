/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.account.SignInMethods
import org.junit.Test

/** W10 § 8.2's snackbar table, with Google's row (google-sign-in § 7). */
class IdentityFlowWordsTest {
    @Test
    fun `Google's flow says Google's words, and a cancel says nothing`() {
        val google = IdentityFlow.AddGoogle
        assertThat(google.authReason()).isEqualTo(SpiralStrings.screen_settings_google_auth_reason)
        assertThat(google.snackbarFor(IdentityFlowEnd.Linked)).isEqualTo(SpiralStrings.screen_settings_google_linked)
        assertThat(google.snackbarFor(IdentityFlowEnd.Taken)).isEqualTo(SpiralStrings.screen_settings_google_taken)
        assertThat(google.snackbarFor(IdentityFlowEnd.Failed)).isEqualTo(SpiralStrings.screen_settings_google_failed)
        assertThat(google.snackbarFor(IdentityFlowEnd.NoDeviceCredential)).isEqualTo(SpiralStrings.screen_settings_sign_in_passcode_required)
        assertThat(google.snackbarFor(IdentityFlowEnd.Cancelled)).isNull()
    }

    /** Any app can send a provider's return: «added» and «taken» wait for the re-read to agree; a failed re-read says nothing of them. */
    @Test
    fun `a provider's «added» and «taken» show only when the re-read agrees`() {
        val linked = SignInMethods(phrase = true, apple = true, isAppleAvailable = true, google = true, isGoogleAvailable = true)
        val notLinked = SignInMethods(phrase = true, apple = false, isAppleAvailable = true, google = false, isGoogleAvailable = true)
        for (flow in listOf(IdentityFlow.AddGoogle, IdentityFlow.AddApple)) {
            assertThat(flow.confirmedSnackbarFor(IdentityFlowEnd.Linked, linked)).isEqualTo(flow.snackbarFor(IdentityFlowEnd.Linked))
            assertThat(flow.confirmedSnackbarFor(IdentityFlowEnd.Linked, notLinked)).isNull()
            assertThat(flow.confirmedSnackbarFor(IdentityFlowEnd.Linked, null)).isNull()
            assertThat(flow.confirmedSnackbarFor(IdentityFlowEnd.Taken, notLinked)).isEqualTo(flow.snackbarFor(IdentityFlowEnd.Taken))
            assertThat(flow.confirmedSnackbarFor(IdentityFlowEnd.Taken, linked)).isNull()
            assertThat(flow.confirmedSnackbarFor(IdentityFlowEnd.Taken, null)).isNull()
            assertThat(flow.confirmedSnackbarFor(IdentityFlowEnd.Failed, null)).isEqualTo(flow.snackbarFor(IdentityFlowEnd.Failed))
            assertThat(flow.confirmedSnackbarFor(IdentityFlowEnd.Cancelled, linked)).isNull()
        }
        // Google's read is Google's: Apple linked doesn't confirm Google
        val appleOnly = notLinked.copy(apple = true)
        assertThat(IdentityFlow.AddGoogle.confirmedSnackbarFor(IdentityFlowEnd.Linked, appleOnly)).isNull()
        // An unknown Google (a server that doesn't say) confirms neither
        val googleUnknown = notLinked.copy(google = null)
        assertThat(IdentityFlow.AddGoogle.confirmedSnackbarFor(IdentityFlowEnd.Taken, googleUnknown)).isNull()
        // The phrase's words don't wait
        assertThat(IdentityFlow.NewPhrase.confirmedSnackbarFor(IdentityFlowEnd.Changed, null)).isEqualTo(SpiralStrings.screen_settings_new_phrase_done)
    }

    @Test
    fun `Apple's words stay Apple's`() {
        val apple = IdentityFlow.AddApple
        assertThat(apple.snackbarFor(IdentityFlowEnd.Linked)).isEqualTo(SpiralStrings.screen_settings_apple_linked)
        assertThat(apple.snackbarFor(IdentityFlowEnd.Taken)).isEqualTo(SpiralStrings.screen_settings_apple_taken)
        assertThat(apple.snackbarFor(IdentityFlowEnd.Failed)).isEqualTo(SpiralStrings.screen_settings_apple_failed)
        assertThat(apple.snackbarFor(IdentityFlowEnd.NoDeviceCredential)).isEqualTo(SpiralStrings.screen_settings_sign_in_passcode_required)
    }
}
