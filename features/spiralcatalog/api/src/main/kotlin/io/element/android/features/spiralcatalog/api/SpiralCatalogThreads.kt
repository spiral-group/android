/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.api

import kotlinx.coroutines.flow.StateFlow

/**
 * The room's side of the generation threads the catalogue opens over it (I7 § 1.5, I6 § 2.2): «Yours»'s rows and «Describe a new one».
 * A thread opens over the room and the catalogue, so Back comes back to the catalogue, and a post sent from it goes into the room. One per
 * room. The ids are Matrix ids as text: this module names no Matrix type.
 */
interface SpiralCatalogThreads {
    /** The generation thread [threadRootEventId] of the DM [dmRoomId]. */
    fun open(dmRoomId: String, threadRootEventId: String)

    /** A new generation thread with the person's agent [agentUserId], with no seed. */
    fun startNew(agentUserId: String)

    /**
     * Whether a new thread's start runs: «Yours» shows «Starting chat…» over itself while it does, as the room's own sits under the
     * catalogue. What goes wrong is told through the app's snackbar, which «Yours» shows too.
     */
    val starting: StateFlow<Boolean>
}
