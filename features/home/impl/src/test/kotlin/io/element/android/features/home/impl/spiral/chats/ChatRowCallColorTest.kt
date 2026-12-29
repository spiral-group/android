/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import com.google.common.truth.Truth.assertThat
import io.element.android.compound.tokens.generated.compoundColorsDark
import io.element.android.compound.tokens.generated.compoundColorsLight
import io.element.android.libraries.eventformatter.api.SpiralCallWords
import io.element.android.libraries.matrix.ui.spiral.color
import org.junit.Test

/** A call's line in the room list (1.0.5): missed in critical red, ringing or live in green, the rest as any message's line. */
class ChatRowCallColorTest {
    @Test
    fun `each tone draws in its colour, in light and dark`() {
        for (colors in listOf(compoundColorsLight, compoundColorsDark)) {
            assertThat(SpiralCallWords.Tone.Critical.color(colors)).isEqualTo(colors.textCriticalPrimary)
            assertThat(SpiralCallWords.Tone.Success.color(colors)).isEqualTo(colors.textSuccessPrimary)
            assertThat(SpiralCallWords.Tone.Secondary.color(colors)).isEqualTo(colors.textSecondary)
        }
    }
}
