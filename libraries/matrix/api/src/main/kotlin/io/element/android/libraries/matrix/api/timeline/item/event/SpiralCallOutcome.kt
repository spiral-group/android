/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.timeline.item.event

import io.element.android.libraries.matrix.api.core.UserId

/**
 * What came of the call a notification rang for, from the memberships in the timeline.
 *
 * @property answeredBy who, other than the caller, joined while it rang, in order.
 * @property answeredTimestamp when the first of [answeredBy] joined.
 * @property joinedBy everyone who joined, the caller too, in order.
 * @property firstJoinedTimestamp when anyone other than the caller first joined.
 * @property ownUserJoined whether this user joined it, on any device.
 * @property endedTimestamp `null` until it has ended.
 */
data class SpiralCallOutcome(
    val answeredBy: List<UserId>,
    val answeredTimestamp: Long?,
    val joinedBy: List<UserId>,
    val firstJoinedTimestamp: Long?,
    val ownUserJoined: Boolean,
    val endedTimestamp: Long?,
)
