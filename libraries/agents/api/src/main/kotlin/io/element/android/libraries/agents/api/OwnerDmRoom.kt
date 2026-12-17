/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import io.element.android.libraries.agents.api.model.AgentDetail
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomInfo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * How long Message on the person's own agent may take in all, under its indicator: whose the agent is, the read of its page, the owner DM
 * it names and the re-invite together, as iOS's `OwnAgentDM.messageDeadline`. Past it the person is told the chat couldn't open.
 */
val messageDeadline: Duration = 15.seconds

/** How long Message waits at most for the owner DM an agent's page names to reach the device, as iOS's `OwnAgentDM.ownerDMRoomWait`. */
val ownerDmRoomWait: Duration = 3.seconds

/** Message's deadline, as the work it bounds sees it. */
class MessageDeadline(private val end: ComparableTimeMark) {
    /** What one stage may take: half the time left, so that the stages after it, the re-invite last, still get their share. */
    val stageWait: Duration get() = (-end.elapsedNow()).coerceAtLeast(Duration.ZERO) / 2

    /** What the owner DM the page names may take to reach the device: [ownerDmRoomWait] at most, and no more than [stageWait]. */
    val namedRoomWait: Duration get() = minOf(ownerDmRoomWait, stageWait)
}

/** What Message did within its deadline. */
sealed interface WithinDeadline<out T> {
    data class Done<T>(val value: T) : WithinDeadline<T>

    /** The deadline passed first, which cancelled what still ran. */
    data object Passed : WithinDeadline<Nothing>
}

/** [block] under one [messageDeadline], read on [timeSource]; each of its stages takes its share through the [MessageDeadline]. */
suspend fun <T> withinMessageDeadline(
    timeSource: TimeSource.WithComparableMarks,
    block: suspend (MessageDeadline) -> T,
): WithinDeadline<T> {
    val deadline = MessageDeadline(timeSource.markNow() + messageDeadline)
    return withTimeoutOrNull(messageDeadline) { WithinDeadline.Done(block(deadline)) } ?: run {
        Timber.w("Message on the person's own agent ran out of time")
        WithinDeadline.Passed
    }
}

/** What Message does with the owner DM an agent's page names (`DECISIONS.md` 2026-11-30, «Завжди власний DM»). */
sealed interface NamedOwnerDm {
    /** It names none, or doesn't say the agent reaches the person there, or names no DM with the agent: the device's order holds. */
    data object None : NamedOwnerDm

    /** That room opens, joined or as its pending invite, never another DM with the agent. */
    data class Open(val roomId: RoomId) : NamedOwnerDm

    /**
     * It didn't reach the device in time, or the person left it or was banned from it: the platform is asked for it, as when nothing is on
     * the device, and no other DM with the agent opens while its room is known (iOS lane P, `76570dc35`).
     */
    data object NotOnDevice : NamedOwnerDm
}

/**
 * The owner DM [detail] names, while the page says the agent reaches the person there. It opens once it is on the device as a direct room
 * with the agent that the person joined or is invited to; the sync may not have brought it yet, so it is waited for up to [wait]. A room the
 * person left or was banned from answers at once: the room's own membership says so, which the room list, leaving such rooms out, can't.
 * A room that isn't a direct room with the agent isn't trusted: the device's order holds.
 */
suspend fun MatrixClient.namedOwnerDm(detail: AgentDetail?, wait: Duration): NamedOwnerDm {
    val named = detail?.takeIf { it.isOwnerDmReachable }?.ownerDmRoomId ?: return NamedOwnerDm.None
    val verdict = getRoomInfo(named).getOrNull()?.let { verdictOn(it, detail.userId) } ?: withTimeoutOrNull(wait) {
        roomListService.allRooms.summaries
            .map { rooms -> rooms.firstOrNull { it.roomId == named }?.let { verdictOn(it.info, detail.userId) } }
            .first { it != null }
    }
    when (verdict) {
        null -> Timber.w("The owner DM the agent's page names didn't reach the device in time; asking the platform for it")
        NamedOwnerDm.None -> Timber.w("The owner DM the agent's page names isn't a direct room with the agent; opening what the device holds")
        NamedOwnerDm.NotOnDevice -> Timber.w("The owner DM the agent's page names was left; asking the platform for it")
        is NamedOwnerDm.Open -> Unit
    }
    return verdict ?: NamedOwnerDm.NotOnDevice
}

private fun verdictOn(info: RoomInfo, agent: UserId): NamedOwnerDm {
    val isOnDevice = info.currentUserMembership == CurrentUserMembership.JOINED || info.currentUserMembership == CurrentUserMembership.INVITED
    // Left or banned: only the platform is asked, which trusts nothing of the room, and a left room may no longer name the agent at all
    if (!isOnDevice) return NamedOwnerDm.NotOnDevice
    val isWithTheAgent = info.isDirect && (info.inviter?.userId == agent || info.heroes.any { it.userId == agent })
    // Never joined for the person: the owner DM is joined only by their own accept (ADR-0017)
    return if (isWithTheAgent) NamedOwnerDm.Open(info.id) else NamedOwnerDm.None
}
