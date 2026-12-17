/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.presence

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.presence.SpiralLastSeen
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState
import io.element.android.libraries.matrix.api.spiral.presence.SpiralUserPresence
import org.matrix.rustcomponents.sdk.PresenceLastSeen
import org.matrix.rustcomponents.sdk.PresenceState
import org.matrix.rustcomponents.sdk.UserPresence
import kotlin.time.Duration.Companion.milliseconds

internal fun UserPresence.map() = SpiralUserPresence(
    userId = UserId(userId),
    state = presence.map(),
    statusMessage = statusMsg,
    lastActiveAgo = lastActiveAgoMs?.coerceAtMost(Long.MAX_VALUE.toULong())?.toLong()?.milliseconds,
    currentlyActive = currentlyActive,
    lastSeen = lastSeen?.map(),
)

internal fun PresenceState.map(): SpiralPresenceState = when (this) {
    PresenceState.ONLINE -> SpiralPresenceState.ONLINE
    PresenceState.UNAVAILABLE -> SpiralPresenceState.UNAVAILABLE
    PresenceState.OFFLINE -> SpiralPresenceState.OFFLINE
}

internal fun SpiralPresenceState.map(): PresenceState = when (this) {
    SpiralPresenceState.ONLINE -> PresenceState.ONLINE
    SpiralPresenceState.UNAVAILABLE -> PresenceState.UNAVAILABLE
    SpiralPresenceState.OFFLINE -> PresenceState.OFFLINE
}

private fun PresenceLastSeen.map(): SpiralLastSeen = when (this) {
    PresenceLastSeen.RECENTLY -> SpiralLastSeen.RECENTLY
    PresenceLastSeen.WITHIN_WEEK -> SpiralLastSeen.WITHIN_WEEK
    PresenceLastSeen.WITHIN_MONTH -> SpiralLastSeen.WITHIN_MONTH
    PresenceLastSeen.LONG_AGO -> SpiralLastSeen.LONG_AGO
}
