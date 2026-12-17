/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.auth

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.auth.OAuthPrompt
import org.junit.Test
import org.matrix.rustcomponents.sdk.OAuthPrompt as RustOAuthPrompt

class SpiralOAuthPromptTest {
    @Test
    fun `the prompt of both buttons is consent`() {
        assertThat(OAuthPrompt.Login.toRustPrompt()).isEqualTo(RustOAuthPrompt.Unknown("consent"))
    }
}
