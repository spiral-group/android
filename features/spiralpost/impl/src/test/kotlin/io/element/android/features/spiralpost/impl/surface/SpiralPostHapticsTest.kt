/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.view.HapticFeedbackConstants
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import org.junit.Test

/** W9 § 8.8: each strength a post may ask for is one of the system's own feedbacks, none forced past the phone's setting. */
class SpiralPostHapticsTest {
    @Test
    fun `light, medium and heavy are a tick, a click and a heavy click, success and warning confirm and reject`() {
        assertThat(SpiralHapticStrength.entries.associateWith { it.feedbackConstant() }).containsExactly(
            SpiralHapticStrength.Light,
            HapticFeedbackConstants.CONTEXT_CLICK,
            SpiralHapticStrength.Medium,
            HapticFeedbackConstants.VIRTUAL_KEY,
            SpiralHapticStrength.Heavy,
            HapticFeedbackConstants.LONG_PRESS,
            SpiralHapticStrength.Success,
            HapticFeedbackConstants.CONFIRM,
            SpiralHapticStrength.Warning,
            HapticFeedbackConstants.REJECT,
        )
    }
}
