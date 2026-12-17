/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.roomselect.api.RoomSelectFilter

/** Where the agent's page goes when its own work decides it. */
interface AgentDetailNavigator {
    fun openRoom(roomId: RoomId)

    /** The person's chats the agent can be added to; the one picked comes back to the page. */
    fun openAddToChatPicker(filter: RoomSelectFilter.AddAgent)
}
