/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.presence

import io.element.android.libraries.matrix.api.core.UserId
import kotlin.time.Duration

/**
 * One user's presence as the server answered.
 *
 * @property userId whose presence it is.
 * @property state the presence the user set.
 * @property statusMessage the user's status text, if any.
 * @property lastActiveAgo measured when the server answered: what is shown later adds the time since.
 * @property currentlyActive whether the user was active within about a minute.
 * @property lastSeen set when either side hides their presence. Then this is all that may be shown.
 */
data class SpiralUserPresence(
    val userId: UserId,
    val state: SpiralPresenceState,
    val statusMessage: String?,
    val lastActiveAgo: Duration?,
    val currentlyActive: Boolean?,
    val lastSeen: SpiralLastSeen?,
)

enum class SpiralPresenceState {
    ONLINE,
    UNAVAILABLE,
    OFFLINE,
}

enum class SpiralLastSeen {
    RECENTLY,
    WITHIN_WEEK,
    WITHIN_MONTH,
    LONG_AGO,
}
