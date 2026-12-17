/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.element.android.libraries.matrix.api.core.SessionId

/**
 * A screen that shows what a direct notification can be about: while it is resumed nothing is shown for it, and opening it takes
 * its notifications off the shade (W1 § 5, § 6; A13 § 2.2).
 */
class SpiralScreenObserver(
    private val onScreen: SpiralOnScreen,
    private val cleaner: SpiralNotificationCleaner,
    private val sessionId: SessionId,
    private val target: SpiralTarget,
) : DefaultLifecycleObserver {
    override fun onResume(owner: LifecycleOwner) {
        onScreen.show(sessionId, target)
        cleaner.clear(sessionId, target)
    }

    override fun onPause(owner: LifecycleOwner) {
        onScreen.hide(sessionId, target)
    }
}
