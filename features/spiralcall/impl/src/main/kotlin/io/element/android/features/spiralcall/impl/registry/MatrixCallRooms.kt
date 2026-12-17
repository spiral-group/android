/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.core.activeAgentHints
import io.element.android.features.spiralcall.core.callScope
import io.element.android.features.spiralcall.core.freshCall
import io.element.android.features.spiralcall.core.isAgent
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.session.CallConfig
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.transport.CallTransportFactory
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.libraries.matrix.api.spiral.rtc.hasOtherDeviceOf
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

@ContributesBinding(AppScope::class)
class MatrixCallRooms(
    private val matrixClientProvider: MatrixClientProvider,
    private val sessionStore: SessionStore,
) : CallRooms {
    override suspend fun isSignedIn(sessionId: SessionId): Boolean = sessionStore.getSession(sessionId.value) != null

    override suspend fun isDm(sessionId: SessionId, roomId: RoomId): Boolean? =
        matrixClientProvider.getOrRestore(sessionId).getOrNull()?.getRoom(roomId)?.use { it.roomInfoFlow.value.isDm }

    override suspend fun open(sessionId: SessionId, roomId: RoomId): CallRoom? {
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return null
        return client.getRoom(roomId)?.let { MatrixCallRoom(it, client.deviceId) }
    }

    override suspend fun decline(sessionId: SessionId, roomId: RoomId, eventId: EventId): Boolean {
        val room = matrixClientProvider.getOrRestore(sessionId).getOrNull()?.getRoom(roomId) ?: return false
        return room.use { runCatchingExceptions { it.declineCall(eventId).getOrThrow() } }
            // The cause's class only: its message may name the ring's event
            .onFailure { Timber.w("Declining the ring failed: %s", it.javaClass.simpleName) }
            .isSuccess
    }
}

/**
 * A ring's room as its watcher sees it. Who of this account is in the call is read from the memberships with their devices, and
 * only while this account is in it; one read session for as long as the room is watched, and a newer room state cancels a read
 * under way, so a slow read never holds back «the caller is gone».
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MatrixCallRoom(val room: BaseRoom, private val ownDeviceId: DeviceId) : CallRoom {
    // Under the monitor: a read and the close run on different threads
    private val lock = Any()
    private var rtc: SpiralRtcSession? = null
    private var isClosed = false

    override val calls: Flow<RoomCall> = room.roomInfoFlow.mapLatest { info ->
        val isMineIn = info.hasRoomCall && room.sessionId in info.activeRoomCallParticipants
        RoomCall(hasCall = info.hasRoomCall, isOtherDeviceOfMineIn = if (isMineIn) isOtherDeviceOfMineIn() else false)
    }

    private suspend fun isOtherDeviceOfMineIn(): Boolean? {
        // A make cancelled by a newer room state is given back by `createRtcSession` itself; one returned is kept or given back here
        val session = synchronized(lock) { rtc } ?: room.spiral.createRtcSession().getOrNull()?.let(::keep) ?: return null
        if (synchronized(lock) { isClosed }) return null
        return session.memberships().getOrNull()?.hasOtherDeviceOf(room.sessionId, ownDeviceId)
    }

    /** The session to read with: [created], or the one another read kept first. One made after the close, or second, is closed. */
    private fun keep(created: SpiralRtcSession): SpiralRtcSession? {
        val kept = synchronized(lock) {
            when {
                isClosed -> null
                rtc != null -> rtc
                else -> created.also { rtc = it }
            }
        }
        if (kept !== created) runCatchingExceptions { created.close() }
        return kept
    }

    override suspend fun declines(eventId: EventId): Flow<UserId> = room.subscribeToCallDecline(eventId)

    override fun close() {
        val held = synchronized(lock) {
            isClosed = true
            rtc.also { rtc = null }
        }
        held?.let { runCatchingExceptions { it.close() } }
        room.close()
    }
}

/** A call's session, opened on its room, with what its screen calls it. */
class OpenedCall(
    val session: CallSession,
    val title: String,
    val avatarUrl: String?,
    val scope: CallScope,
    val isRoomEncrypted: Boolean,
    /** Frees the room once the call is over. */
    val close: () -> Unit,
    /** Frees the session and the room of a call that never started. */
    private val discardUnstarted: () -> Unit,
) {
    fun discard() {
        runCatchingExceptions { discardUnstarted() }
    }
}

/** A call's scope and what a fresh call sends. */
internal data class CallShape(val scope: CallScope, val freshCall: FreshCall)

/**
 * [info]'s call shape, [activeAgentHints] of its joined members being this server's agents its member hint names: the scope and the ring
 * limit leave them out (W7 § 1, docs/DESIGNS/assistants-functional-members.md § 5). Who else is in the room are its heroes.
 */
internal fun callShape(info: RoomInfo, activeAgentHints: Int, ownUserId: SessionId): CallShape {
    val joined = info.joinedMembersCount.toInt()
    val scope = callScope(
        isDm = info.isDm,
        joinedMembers = joined,
        activeServiceMembers = activeAgentHints,
        otherMemberIds = info.heroes.filter { it.userId != ownUserId }.map { it.userId.value },
        ownUserId = ownUserId.value,
    )
    val fresh = freshCall(isDm = info.isDm, isSpace = info.isSpace, isPrivate = info.isPublic?.not(), members = joined - activeAgentHints)
    return CallShape(scope, fresh)
}

/**
 * How many of the room's joined members are this server's agents its member hint names ([activeAgentHints]). Whoever may write the hint
 * can name agents that never joined, and the SDK counts a hinted user with no member event as active, so its count is not trusted: when
 * the hint names one of our agents, the room's members are read (the room was just opened, so nothing has read them yet) and only the
 * joined hinted agents count. A read that fails or passes [MEMBERS_READ_TIMEOUT] still leaves the stored members it published, used when
 * they hold every joined member. Without them a group counts none and a DM the SDK's count ([activeAgentHints]). A hint that can't be
 * read leaves nobody out, as before the hint: an agent then counts towards the ring limit (a ring too few, never a failed call), and the
 * scope still knows it by its id.
 */
private suspend fun BaseRoom.joinedHintedAgents(ownUserId: SessionId): Int {
    val hint = spiral.memberHint().getOrElse {
        Timber.w("The room's member hint couldn't be read: %s", it.javaClass.simpleName)
        return 0
    }
    if (hint.serviceMembers.none { isAgent(it, ownUserId.value) }) return 0
    withTimeoutOrNull(MEMBERS_READ_TIMEOUT) { runCatchingExceptions { updateMembers() } }
    val joined = membersStateFlow.value.roomMembers()
        ?.filter { it.membership == RoomMembershipState.JOIN }
        ?.map { it.userId.value }
        ?.takeIf { it.isNotEmpty() && it.size >= info().joinedMembersCount }
    if (joined == null) Timber.w("The room's members couldn't be read for the call; its hinted agents are counted without them")
    return activeAgentHints(info().isDm, hint.serviceMembers, hint.activeServiceMembersCount.toInt(), joined, ownUserId.value)
}

/** How long a call waits for the room's members before it counts its hinted agents without them (iOS waits as long, `ambiguousMembersWait`). */
private val MEMBERS_READ_TIMEOUT = 5.seconds

/** Opens a call's session on its room; a seam, so the registry's rules run with fake sessions. */
fun interface CallSessions {
    /**
     * Call [id] (minted by the registry) in [roomId] of [sessionId], with [media]. [isAnswer]: the person answered a ring, so
     * the join sends nothing and waits for the caller. The session runs in [scope], on the calls' thread, outliving every
     * screen. Null when the room can't be found or its session can't be made.
     */
    suspend fun open(id: String, sessionId: SessionId, roomId: RoomId, media: CallMedia, isAnswer: Boolean, scope: CoroutineScope): OpenedCall?
}

@ContributesBinding(AppScope::class)
class MatrixCallSessions(
    private val matrixClientProvider: MatrixClientProvider,
    private val transportFactory: CallTransportFactory,
    private val audio: CallAudio,
    private val dispatcher: CallDispatcher,
    private val clock: CallClock,
) : CallSessions {
    override suspend fun open(id: String, sessionId: SessionId, roomId: RoomId, media: CallMedia, isAnswer: Boolean, scope: CoroutineScope): OpenedCall? {
        val room = matrixClientProvider.getOrRestore(sessionId).getOrNull()?.getRoom(roomId) ?: return null
        var rtc: SpiralRtcSession? = null
        var isHandedOver = false
        try {
            rtc = room.spiral.createRtcSession().getOrElse {
                Timber.w("The call's MatrixRTC session couldn't be made: %s", it.javaClass.simpleName)
                return null
            }
            val shape = callShape(room.info(), room.joinedHintedAgents(sessionId), sessionId)
            return openedCall(id, sessionId, roomId, media, isAnswer, scope, room, rtc, shape).also { isHandedOver = true }
        } finally {
            // Cancelled by the registry's bound, a failure, or a throw on the way: the room and its session are given back
            if (!isHandedOver) {
                rtc?.let { runCatchingExceptions { it.close() } }
                room.close()
            }
        }
    }

    private fun openedCall(
        id: String,
        sessionId: SessionId,
        roomId: RoomId,
        media: CallMedia,
        isAnswer: Boolean,
        scope: CoroutineScope,
        room: BaseRoom,
        rtc: SpiralRtcSession,
        shape: CallShape,
    ): OpenedCall {
        val info = room.roomInfoFlow.value
        val others = info.heroes.filter { it.userId != sessionId }
        val callScope = shape.scope
        val fresh = shape.freshCall
        val config = CallConfig(
            scope = callScope,
            media = media,
            isAnswer = isAnswer,
            isRoomEncrypted = info.isEncrypted == true,
            // A room whose call runs is joined without a word (W7 § 3); the session settles a call that is only our own membership
            notification = if (isAnswer || info.hasRoomCall) null else fresh,
            freshCall = fresh,
        )
        val session = CallSession(
            id = id,
            config = config,
            rtc = rtc,
            transportFactory = transportFactory,
            declines = { eventId -> room.subscribeToCallDecline(eventId) },
            audio = audio,
            dispatcher = dispatcher.get(),
            scope = scope,
            elapsedRealtime = clock::now,
        )
        val other = others.singleOrNull().takeIf { info.isDm }
        return OpenedCall(
            session = session,
            title = other?.displayName ?: info.name ?: other?.userId?.value ?: roomId.value,
            avatarUrl = if (info.isDm) other?.avatarUrl ?: info.avatarUrl else info.avatarUrl,
            scope = callScope,
            isRoomEncrypted = config.isRoomEncrypted,
            close = room::close,
            discardUnstarted = {
                rtc.close()
                room.close()
            },
        )
    }
}
