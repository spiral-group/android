/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.test.notifications

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.api.notifications.OnMissedCallNotificationHandler

class FakeOnMissedCallNotificationHandler(
    var addMissedCallNotificationLambda: (SessionId, RoomId, EventId) -> Unit = { _, _, _ -> }
) : OnMissedCallNotificationHandler {
    /** AGENT-PLATFORM: the missed calls posted while another call was live (W7 § 8.3). */
    val duringCall = mutableListOf<EventId>()

    override suspend fun addMissedCallNotification(
        sessionId: SessionId,
        roomId: RoomId,
        eventId: EventId,
        duringCall: Boolean, // AGENT-PLATFORM
    ) {
        if (duringCall) this.duringCall += eventId // AGENT-PLATFORM
        addMissedCallNotificationLambda(sessionId, roomId, eventId)
    }
}
