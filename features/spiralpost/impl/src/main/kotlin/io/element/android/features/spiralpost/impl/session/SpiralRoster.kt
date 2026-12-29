/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembersState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration

/**
 * A room's roster loaded from the server, or none. The room's `updateMembers()` never says how its load went: a failed load leaves the
 * room's members [RoomMembersState.Error], and a load already running returns at once, its answer still to come. So the answer is the
 * state the load settles in, within [wait]: [RoomMembersState.Ready]'s members, or none for an error or a load that hasn't landed.
 */
internal object SpiralRoster {
    suspend fun load(room: BaseRoom, wait: Duration): List<RoomMember>? {
        val settled = withTimeoutOrNull(wait) {
            runCatchingExceptions { room.updateMembers() }.fold(
                onSuccess = { room.membersStateFlow.first { it is RoomMembersState.Ready || it is RoomMembersState.Error } },
                onFailure = { RoomMembersState.Error(it) },
            )
        }
        return when (settled) {
            is RoomMembersState.Ready -> settled.roomMembers
            null -> null.also { Timber.w("A room's roster didn't load in time") }
            is RoomMembersState.Error, is RoomMembersState.Pending, RoomMembersState.Unknown -> null.also { Timber.w("A room's roster didn't load") }
        }
    }
}
