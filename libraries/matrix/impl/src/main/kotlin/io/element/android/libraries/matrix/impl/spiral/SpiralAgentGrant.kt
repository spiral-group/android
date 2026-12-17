/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralAgentGrantException
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import org.matrix.rustcomponents.sdk.Room
import timber.log.Timber
import kotlin.coroutines.cancellation.CancellationException

/**
 * The state types an agent keeps about itself in a room. It joins at the default power level, which may not send state.
 */
internal val SPIRAL_AGENT_STATE_TYPES = listOf("com.spiral.tools", "io.element.functional_members")

/**
 * Lets a local agent keep its own state, before it is invited: it joins at once and writes its state only then.
 * A user who may not edit the power levels still adds the agent, whose tools then come as messages. A request that failed
 * throws [SpiralAgentGrantException], so the invite fails, says why, and can be tried again. Does nothing for a person or another server's agent.
 */
internal suspend fun Room.grantSpiralAgentState(userId: UserId, ownUserId: UserId) {
    if (!SpiralAgentId.isLocalAgent(userId.value, ownUserId.value)) return
    val isGranted = try {
        allowStateTypesAtDefaultLevel(SPIRAL_AGENT_STATE_TYPES)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw SpiralAgentGrantException(e)
    }
    Timber.d("Agent $userId may keep its state in ${id()}: $isGranted")
}
