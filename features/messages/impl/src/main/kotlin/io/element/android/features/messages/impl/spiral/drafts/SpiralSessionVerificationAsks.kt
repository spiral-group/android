/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.RoomScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * «Review» on the room's line for a move refused because this session isn't verified (`CrossVerificationRequired`): the room's flow opens
 * Element's own verification of this session, as its first run does ([asks]). Asked while no flow listens, nothing opens.
 */
@SingleIn(RoomScope::class)
@Inject
class SpiralSessionVerificationAsks {
    private val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val asks: Flow<Unit> = asked.asSharedFlow()

    fun ask() {
        asked.tryEmit(Unit)
    }
}
