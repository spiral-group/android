/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

import androidx.core.app.NotificationCompat
import io.element.android.libraries.matrix.api.core.SessionId

/**
 * Approve and Reject on an approval's notification (W1 § 8, W5 § 11). Asked only when the rule allows buttons: an approval that isn't
 * a block request, no app PIN, Android 12+. A19-3 draws them; until then there are none.
 */
fun interface ApprovalNotificationActions {
    fun build(sessionId: SessionId, approvalId: String, reason: String?): List<NotificationCompat.Action>
}
