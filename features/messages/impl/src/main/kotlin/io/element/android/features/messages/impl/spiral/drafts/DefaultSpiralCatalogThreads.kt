/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeRoutes
import io.element.android.features.spiralcatalog.api.SpiralCatalogThreads
import io.element.android.features.spiralpost.api.SpiralOpenedThreads
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toThreadId
import io.element.android.libraries.matrix.api.room.BaseRoom
import kotlinx.coroutines.flow.StateFlow

/**
 * The threads the catalogue opens over this room (I7 § 1.5): an earlier one, and a new one with the agent chosen, both as the catalogue's
 * own starts ([SpiralPostStarts.fromCatalogue]), so a post sent from either goes into this room (iOS `publishRoom: here`).
 */
@ContributesBinding(RoomScope::class)
class DefaultSpiralCatalogThreads(
    private val room: BaseRoom,
    private val starts: SpiralPostStarts,
    private val openedThreads: SpiralOpenedThreads,
    private val homeRoutes: HomeRoutes,
) : SpiralCatalogThreads {
    override fun open(dmRoomId: String, threadRootEventId: String) {
        val root = EventId(threadRootEventId)
        openedThreads.opened(root, room.roomId, publishRoomId = room.roomId)
        homeRoutes.open(HomeRoute.Thread(RoomId(dmRoomId), root.toThreadId(), overRoomId = room.roomId))
    }

    override fun startNew(agentUserId: String) = starts.fromCatalogue(UserId(agentUserId), SpiralThreadOpeners())

    override val starting: StateFlow<Boolean> get() = starts.starting
}
