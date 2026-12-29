/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications.factories

import androidx.annotation.ColorInt
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_COLOR_INT
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.push.impl.notifications.spiral.spiralNotificationAccountLabel
import io.element.android.libraries.sessionstorage.test.aSessionData

fun aNotificationAccountParams(
    user: MatrixUser = aMatrixUser(),
    @ColorInt color: Int = A_COLOR_INT,
    showSessionId: Boolean = false,
    // AGENT-PLATFORM (1.0.5, Q11): the production label of an account whose saved name is the user's
    accountLabel: String = listOf(aSessionData(sessionId = user.userId.value, userDisplayName = user.displayName))
        .spiralNotificationAccountLabel(user.userId),
) = NotificationAccountParams(
    user = user,
    color = color,
    showSessionId = showSessionId,
    accountLabel = accountLabel,
)
