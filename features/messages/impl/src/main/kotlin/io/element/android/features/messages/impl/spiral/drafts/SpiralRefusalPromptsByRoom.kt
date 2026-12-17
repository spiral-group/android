/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralElapsedClock
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.room.BaseRoom
import java.util.WeakHashMap

/**
 * The resolve sheet of each open room, kept with the room rather than with its graph (RELEASE-1.0.5, the catalogue's Send across a
 * recreation). A font-size or language change makes the room's graph again, while the room, and every send running in its scope, stays:
 * a question a send is waiting on must be the one the room's screens show when they come back, or nothing can ever answer it. A room
 * closed and gone takes its sheet with it.
 */
@SingleIn(AppScope::class)
@Inject
class SpiralRefusalPromptsByRoom(private val clock: SpiralElapsedClock) {
    private val byRoom = WeakHashMap<BaseRoom, SpiralRefusalPrompts>()

    @Synchronized
    fun of(room: BaseRoom): SpiralRefusalPrompts = byRoom.getOrPut(room) { SpiralRefusalPrompts(clock) }
}

@BindingContainer
@ContributesTo(RoomScope::class)
object SpiralRefusalPromptsBindingContainer {
    /** The room's one sheet: its drafts', its threads' starts', the moves line's and the catalogue's Send's (I7 § 2.4). */
    @Provides
    fun providesSpiralRefusalPrompts(byRoom: SpiralRefusalPromptsByRoom, room: BaseRoom): SpiralRefusalPrompts = byRoom.of(room)

    @Provides
    fun providesSpiralSendRefusalSheet(prompts: SpiralRefusalPrompts): SpiralSendRefusalSheet = prompts
}
