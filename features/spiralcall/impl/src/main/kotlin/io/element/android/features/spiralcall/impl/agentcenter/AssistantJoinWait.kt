/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.libraries.agentplatform.api.RoomKindWait
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** How long after the assistant came a write goes again, as the room tools' (`AGENT_JOIN_GRACE`): the platform hears of it as the app does. */
private val JOIN_GRACE = 500.milliseconds

/**
 * The waits of one control's write on the platform's 503. The first that sees the [assistant] come into the call since the write began ends
 * soon after: the 503 was about its absence. An assistant that was there all along ends none, nor do the waits after its coming.
 */
internal class AssistantJoinWait(
    private val agentsInCall: StateFlow<Set<String>>,
    private val assistant: String?,
) : RoomKindWait {
    private var isAwaited = assistant != null && assistant !in agentsInCall.value

    override suspend fun wait(delay: Duration) {
        if (!isAwaited) return delay(delay)
        withTimeoutOrNull(delay) {
            agentsInCall.first { assistant in it }
            isAwaited = false
            delay(JOIN_GRACE)
        }
    }
}
