/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.invite

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.AssistantInviteCandidate
import io.element.android.libraries.agents.api.AssistantInviteGuard
import io.element.android.libraries.agents.api.AssistantInviteWatch
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Two answers are checked before they are trusted (W5 § 12). «Someone else's» is read again once per inviter: spaces read before the
 * person's assistant existed, a new account's first minute, say so of their own assistant too. «Can't tell» hides Decline for
 * [AssistantInvite.unconfirmedLimit] from the first such answer, a read on its way or not; after it the invite is
 * [AssistantInvite.Undetermined] until a real answer, so a stranger's assistant can still be declined, behind a warning. Later reads
 * don't hide Decline again.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class, binding = binding<AssistantInviteWatch>())
@ContributesBinding(SessionScope::class, binding = binding<AssistantInviteGuard>())
class DefaultAssistantInviteWatch(
    private val store: AgentsStore,
    private val client: MatrixClient,
    private val timeSource: TimeSource,
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
) : AssistantInviteWatch, AssistantInviteGuard {
    private val lock = Any()

    /** Inviters whose «someone else's» is being read again, and those whose answer came after that read. */
    private val rechecking = HashSet<UserId>()
    private val rechecked = HashSet<UserId>()

    /** Since when each inviter's owner hasn't been told; a real answer removes it. */
    private val unconfirmedSince = HashMap<UserId, TimeMark>()

    /** Inviters whose spaces were read once more when their bound ended; only then is the invite undetermined. */
    private val boundRereading = HashSet<UserId>()
    private val boundReread = HashSet<UserId>()

    /** Moves when a recheck is answered or a bound ends. */
    private val changes = MutableStateFlow(0L)

    override fun states(candidates: Flow<List<AssistantInviteCandidate>>): Flow<ImmutableMap<RoomId, AssistantInvite>> = channelFlow {
        var shown: AutoCloseable? = null
        var hasLooked = false
        try {
            candidates.map { it.distinct() }.distinctUntilChanged().collectLatest { list ->
                val inviters = list.map { it.inviterId }.distinct()
                if (inviters.isEmpty()) {
                    shown?.close()
                    shown = null
                    send(persistentMapOf())
                    return@collectLatest
                }
                if (shown == null) shown = store.show(AgentsResource.Spaces)
                val ownerships = combine(inviters.map { inviter -> store.ownership(inviter).map { inviter to it } }) { it.toMap() }
                combine(ownerships, changes) { owned, _ -> owned }.collectLatest { owned ->
                    if (!hasLooked) {
                        hasLooked = true
                        // The screen shows again: an owner that a failed read couldn't tell is asked about again
                        if (owned.values.any { it == AgentOwnership.Unknown(isReading = false) }) store.refresh(AgentsResource.Spaces)
                    }
                    val looks = synchronized(lock) { inviters.associateWith { look(it, owned.getValue(it)) } }
                    send(list.associate { it.roomId to looks.getValue(it.inviterId).invite }.toImmutableMap())
                    looks.values.mapNotNull { it.untilUndetermined }.minOrNull()?.let { wait ->
                        delay(wait)
                        changes.update { it + 1 }
                    }
                }
            }
        } finally {
            shown?.close()
        }
    }

    override suspend fun check(roomId: RoomId): AssistantInvite {
        val info = client.getRoom(roomId)?.use { it.info() }
        if (info == null) {
            Timber.w("Can't tell an invite whose room isn't there")
            return AssistantInvite.Unconfirmed(isReading = false)
        }
        val inviter = info.inviter?.userId
        if (inviter == null) {
            // Who sent a direct invite can't be told: it may be the person's assistant
            return if (info.isDirect) AssistantInvite.Unconfirmed(isReading = false) else AssistantInvite.None
        }
        if (!AssistantInvite.isCandidate(inviter.value, info.isDirect)) return AssistantInvite.None
        val ownership = store.ownership(inviter).first()
        return synchronized(lock) { look(inviter, ownership).invite }
    }

    /** Under [lock]. */
    private fun look(inviter: UserId, ownership: AgentOwnership): Look {
        val isRechecked = inviter in rechecked
        val isAwaitingRecheck = ownership == AgentOwnership.SomeoneElses && !isRechecked
        if (isAwaitingRecheck) recheck(inviter)
        val since = if (ownership is AgentOwnership.Unknown || isAwaitingRecheck) {
            unconfirmedSince.getOrPut(inviter) { timeSource.markNow() }
        } else {
            unconfirmedSince.remove(inviter)
            boundReread.remove(inviter)
            null
        }
        val unconfirmedFor = since?.elapsedNow()
        val invite = AssistantInvite.of(inviter.value, isDirect = true, ownership, isRechecked, unconfirmedFor)
        if (invite == AssistantInvite.Undetermined && inviter !in boundReread) {
            // The bound ended: the spaces are read once more before Decline is offered
            rereadAtBound(inviter)
            return Look(AssistantInvite.Unconfirmed(isReading = true), untilUndetermined = null)
        }
        val untilUndetermined = unconfirmedFor?.takeIf { invite is AssistantInvite.Unconfirmed }?.let { AssistantInvite.unconfirmedLimit - it }
        return Look(invite, untilUndetermined)
    }

    /** Under [lock]. */
    private fun recheck(inviter: UserId) {
        if (!rechecking.add(inviter)) return
        sessionCoroutineScope.launch {
            store.reread(AgentsResource.Spaces)
            synchronized(lock) {
                rechecking.remove(inviter)
                rechecked.add(inviter)
            }
            changes.update { it + 1 }
        }
    }

    /** Under [lock]. */
    private fun rereadAtBound(inviter: UserId) {
        if (!boundRereading.add(inviter)) return
        sessionCoroutineScope.launch {
            store.reread(AgentsResource.Spaces)
            synchronized(lock) {
                boundRereading.remove(inviter)
                boundReread.add(inviter)
            }
            changes.update { it + 1 }
        }
    }

    private data class Look(val invite: AssistantInvite, val untilUndetermined: Duration?)
}
