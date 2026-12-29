/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcall.api.CallsHere
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId

@ContributesBinding(AppScope::class)
class DefaultCallsHere(private val registry: CallRegistry) : CallsHere {
    override fun isIn(sessionId: SessionId, roomId: RoomId): Boolean =
        registry.calls.value.values.any { it.sessionId == sessionId && it.roomId == roomId && !it.state.isOver }
}
