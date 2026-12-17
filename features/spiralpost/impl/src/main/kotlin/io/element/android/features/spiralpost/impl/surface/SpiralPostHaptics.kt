/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.view.HapticFeedbackConstants
import androidx.annotation.RequiresApi
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay

/**
 * A post's `ui.haptic` as Android's own touch feedback (W9 § 8.8), played by the view it shows in: `View.performHapticFeedback` honours the
 * phone's touch-feedback setting and needs no `VIBRATE` permission. Light, medium and heavy are a tick, a click and a heavy click; success
 * and warning are the system's confirm and reject (Android 11, below live posts' floor anyway).
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
internal fun SpiralHapticStrength.feedbackConstant(): Int = when (this) {
    SpiralHapticStrength.Light -> HapticFeedbackConstants.CONTEXT_CLICK
    SpiralHapticStrength.Medium -> HapticFeedbackConstants.VIRTUAL_KEY
    SpiralHapticStrength.Heavy -> HapticFeedbackConstants.LONG_PRESS
    SpiralHapticStrength.Success -> HapticFeedbackConstants.CONFIRM
    SpiralHapticStrength.Warning -> HapticFeedbackConstants.REJECT
}
