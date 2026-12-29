/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.workmanager.api

import io.element.android.libraries.matrix.api.core.SessionId

/**
 * Schedules background work, wrapping `WorkManager` so the rest of the app does not depend on it directly.
 */
interface WorkManagerScheduler {
    /**
     * Submits a new work request built from [workManagerRequestBuilder] to run in `WorkManager`.
     *
     * @param workManagerRequestBuilder describes the work to schedule.
     */
    suspend fun submit(workManagerRequestBuilder: WorkManagerRequestBuilder)

    /**
     * Checks if there are any pending requests scheduled for the provided [sessionId] and [requestType].
     *
     * @param sessionId the session the work belongs to.
     * @param requestType the kind of work to look for.
     */
    fun hasPendingWork(sessionId: SessionId, requestType: WorkManagerRequestType): Boolean

    /**
     * Cancel pending work requests for the session [SessionId].
     * If [requestType] is provided, it will only cancel requests for that type, otherwise it will cancel all requests.
     *
     * @param sessionId the session whose work is cancelled.
     * @param requestType the kind of work to cancel, or `null` to cancel every kind.
     */
    fun cancel(sessionId: SessionId, requestType: WorkManagerRequestType? = null)
}

fun workManagerTag(sessionId: SessionId, requestType: WorkManagerRequestType): String {
    val prefix = when (requestType) {
        WorkManagerRequestType.NOTIFICATION_SYNC -> "notifications"
        WorkManagerRequestType.DB_VACUUM -> "db_vacuum"
        WorkManagerRequestType.SEARCH_BACKFILL -> "search_backfill"
        WorkManagerRequestType.SPIRAL_PUSH_DEVICE -> "spiral_push_device" // AGENT-PLATFORM: cancelled with the session (A13 § 5.4)
        WorkManagerRequestType.SPIRAL_APPROVAL_ACTION -> "spiral_approval_action" // AGENT-PLATFORM: cancelled with the session (W5 § 11.2)
        WorkManagerRequestType.SPIRAL_CALL_DECLINE -> "spiral_call_decline" // AGENT-PLATFORM: cancelled with the session (K1-K3 § 6.3)
        WorkManagerRequestType.SPIRAL_OWED_END -> "spiral_owed_end" // AGENT-PLATFORM: cancelled with the session
    }
    return "$prefix-$sessionId"
}

enum class WorkManagerRequestType {
    NOTIFICATION_SYNC,
    DB_VACUUM,
    SEARCH_BACKFILL,
    SPIRAL_PUSH_DEVICE, // AGENT-PLATFORM: the platform's push registry (A13 § 5.4)
    SPIRAL_APPROVAL_ACTION, // AGENT-PLATFORM: Approve or Reject tapped on an approval's notification (W5 § 11.2)
    SPIRAL_CALL_DECLINE, // AGENT-PLATFORM: a ring's Decline that a receiver couldn't send in its time (K1-K3 § 6.3 row 5)
    SPIRAL_OWED_END, // AGENT-PLATFORM: a removal of one's own assistant that the server hasn't answered yet
}
