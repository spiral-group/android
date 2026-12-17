/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.flow.StateFlow

/**
 * What a screen shows, of what a direct notification can be about, so that nothing is shown for it while it is open (W1 § 5,
 * A13 § 7.5). A screen calls [show] when it is resumed and [hide] when it is paused or leaves.
 */
interface SpiralOnScreen {
    val shown: StateFlow<Shown?>

    fun show(sessionId: SessionId, target: SpiralTarget)

    /** Only when it is the one shown: a screen pushed over it has said what it shows already. */
    fun hide(sessionId: SessionId, target: SpiralTarget)

    data class Shown(val sessionId: SessionId, val target: SpiralTarget)
}
