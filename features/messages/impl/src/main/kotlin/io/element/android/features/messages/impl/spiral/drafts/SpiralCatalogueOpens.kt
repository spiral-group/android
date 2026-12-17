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
 * «Interactive post» in the composer's «+», for a person with one agent (I7 § 1.1): the room's flow pushes the catalogue over the room
 * ([opens]). Asked while no flow listens, nothing opens.
 */
@SingleIn(RoomScope::class)
@Inject
class SpiralCatalogueOpens {
    private val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val opens: Flow<Unit> = asked.asSharedFlow()

    fun open() {
        asked.tryEmit(Unit)
    }
}
