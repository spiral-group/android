/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralPostViewers
import io.element.android.libraries.di.RoomScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The room's timelines report their viewer here; open while any of them has one. */
@SingleIn(RoomScope::class)
@ContributesBinding(RoomScope::class)
class DefaultSpiralPostViewers : SpiralPostViewers {
    private val openIn = mutableSetOf<Any>()
    private val open = MutableStateFlow(false)
    override val isOpen: StateFlow<Boolean> = open.asStateFlow()

    /** [timeline]'s viewer opened or closed (a closed timeline reports false). Main thread. */
    fun report(timeline: Any, isOpen: Boolean) {
        if (isOpen) openIn += timeline else openIn -= timeline
        open.value = openIn.isNotEmpty()
    }
}
