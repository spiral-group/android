/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.login.impl.classic.DefaultElementClassicConnection
import io.element.android.features.login.impl.classic.ElementClassicConnection
import io.element.android.features.login.impl.classic.ElementClassicConnectionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Never looks for Element Classic on the device: its accounts are not Spiral's.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [DefaultElementClassicConnection::class])
class SpiralElementClassicConnection : ElementClassicConnection {
    override val stateFlow: StateFlow<ElementClassicConnectionState> =
        MutableStateFlow(ElementClassicConnectionState.ElementClassicNotFound)

    override fun start() = Unit

    override fun stop() = Unit

    override fun requestSession() = Unit
}
