/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.room

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.spiralrules.people.PeopleCount
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * A room's people, as «People» counts them ([PeopleCount]: the members the room's hint names left out, [RoomMember.isServiceMember]), from
 * [membersState]; null until read. A first read that failed with nothing cached is not an answer: it is read again
 * ([RetryFailedMembersRead]) while the caller shows.
 */
@Composable
fun BaseRoom.rememberPeopleCount(membersState: RoomMembersState, joinedMembersCount: Long): Long? {
    RetryFailedMembersRead(membersState)
    return remember(membersState, joinedMembersCount) {
        val joined = membersState.roomMembers()?.filter { it.membership == RoomMembershipState.JOIN }
        PeopleCount.of(joined, joinedMembersCount, RoomMember::isServiceMember)
    }
}

/** Reads the members again after a read failed with none cached, waiting longer each time ([membersReadRetryDelay]), until one answers. */
@Composable
fun BaseRoom.RetryFailedMembersRead(membersState: RoomMembersState) {
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(membersState) {
        when {
            membersState is RoomMembersState.Error && membersState.roomMembers().isNullOrEmpty() -> {
                delay(membersReadRetryDelay(attempt))
                attempt++
                runCatchingExceptions { updateMembers() }
            }
            membersState is RoomMembersState.Ready -> attempt = 0
            else -> Unit
        }
    }
}

/** 5 s, then twice as long each time, at most a minute. */
fun membersReadRetryDelay(attempt: Int): Duration = (5.seconds * (1 shl attempt.coerceIn(0, 4))).coerceAtMost(60.seconds)
