/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.item.event

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.SpiralCallOutcome
import org.matrix.rustcomponents.sdk.RtcCallOutcome

internal fun RtcCallOutcome.map() = SpiralCallOutcome(
    answeredBy = answeredBy.map(::UserId),
    answeredTimestamp = answeredTsMillis?.toLong(),
    joinedBy = joinedBy.map(::UserId),
    firstJoinedTimestamp = firstJoinedTsMillis?.toLong(),
    ownUserJoined = ownUserJoined,
    endedTimestamp = endedTsMillis?.toLong(),
    agentsAnswer = agentsAnswer,
)
