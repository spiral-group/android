/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralOnScreen
import io.element.android.libraries.spiralpush.api.SpiralTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultSpiralOnScreen : SpiralOnScreen {
    private val state = MutableStateFlow<SpiralOnScreen.Shown?>(null)
    override val shown: StateFlow<SpiralOnScreen.Shown?> = state.asStateFlow()

    override fun show(sessionId: SessionId, target: SpiralTarget) {
        state.value = SpiralOnScreen.Shown(sessionId, target)
    }

    override fun hide(sessionId: SessionId, target: SpiralTarget) {
        state.update { if (it == SpiralOnScreen.Shown(sessionId, target)) null else it }
    }
}
