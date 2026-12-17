/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralPostNotice
import io.element.android.features.spiralpost.api.SpiralPostNotices
import io.element.android.libraries.di.RoomScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** The room's posts' sessions tell their notices here. */
@SingleIn(RoomScope::class)
@ContributesBinding(RoomScope::class)
class DefaultSpiralPostNotices : SpiralPostNotices {
    private val heard = MutableSharedFlow<SpiralPostNotice>(extraBufferCapacity = MAX_IN_FLIGHT, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val notices: SharedFlow<SpiralPostNotice> = heard.asSharedFlow()

    /** Never waits: a burst past [MAX_IN_FLIGHT] keeps the newest. */
    fun tell(notice: SpiralPostNotice) {
        heard.tryEmit(notice)
    }

    private companion object {
        const val MAX_IN_FLIGHT = 8
    }
}
