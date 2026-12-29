/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.notification.NotificationData
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.tests.testutils.lambda.lambdaError

class FakeCallNotificationEventResolver(
    var resolveEventLambda: (sessionId: SessionId, notificationData: NotificationData, forceNotify: Boolean) -> Result<NotifiableEvent> = { _, _, _ ->
        lambdaError()
    },
) : CallNotificationEventResolver {
    /** AGENT-PLATFORM: when the last event's push came to this phone, as it was told. */
    var landedAt: Long? = null

    override suspend fun resolveEvent( // AGENT-PLATFORM
        sessionId: SessionId,
        notificationData: NotificationData,
        forceNotify: Boolean,
        duringCall: Boolean,
        landedAt: Long?,
    ): Result<NotifiableEvent> {
        this.landedAt = landedAt
        return resolveEventLambda(sessionId, notificationData, forceNotify)
    }
}
