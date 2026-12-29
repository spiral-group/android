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
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsFactory
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.language.CallLanguage
import io.element.android.features.spiralcall.impl.language.CallLanguages
import io.element.android.features.spiralcall.impl.session.CallConfig
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.transport.CallTransportFactory
import io.element.android.libraries.agents.api.OwnAgentsOfAccounts
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.api.spiral.calls.SpiralAssistantChat
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRules
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslation
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslations
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslatedCall
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.libraries.matrix.api.spiral.rtc.hasOtherDeviceOf
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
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

    override suspend fun decline(sessionId: SessionId, roomId: RoomId, eventId: EventId): DeclineSend {
        // An account still restoring (no network, a slow store) may be there on the next try; a room it doesn't have won't
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return DeclineSend.TRANSIENT
        val room = client.getRoom(roomId) ?: return DeclineSend.REFUSED.also { Timber.w("The ring's room isn't known; nothing declined") }
        val failure = room.use { it.spiral.declineCall(eventId) }.exceptionOrNull() ?: return DeclineSend.SENT
        // The failure's kind and counts only: the SDK's error names users and devices
        val refusal = failure as? SpiralDirectSendException ?: SpiralDirectSendException.Failed()
        Timber.w("Declining the ring failed: %s", refusal.logDescription)
        return if (refusal is SpiralDirectSendException.Transient) DeclineSend.TRANSIENT else DeclineSend.REFUSED
    }
}

/**
 * A ring's room as its watcher sees it. Who of this account is in the call is read from the memberships with their devices, and
 * only while this account is in it; one read session for as long as the room is watched, and a newer room state cancels a read
 * under way, so a slow read never holds back a newer answer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MatrixCallRoom(val room: BaseRoom, private val ownDeviceId: DeviceId) : CallRoom {
    // Under the monitor: a read and the close run on different threads
    private val lock = Any()
    private var rtc: SpiralRtcSession? = null
    private var isClosed = false

    override val otherDeviceOfMineIn: Flow<Boolean?> = room.roomInfoFlow.mapLatest { info ->
        val isMineIn = info.hasRoomCall && room.sessionId in info.activeRoomCallParticipants
        if (isMineIn) isOtherDeviceOfMineIn() else false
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

    override val updates: Flow<Unit> = room.spiral.roomInfoUpdates

    override suspend fun declines(eventId: EventId): Flow<UserId> = room.subscribeToCallDecline(eventId)

    override suspend fun ringState(ring: SpiralRtcRing): Result<SpiralRingState> = room.spiral.ringState(ring)

    override fun close() {
        val held = synchronized(lock) {
            isClosed = true
            rtc.also { rtc = null }
        }
        held?.let { runCatchingExceptions { it.close() } }
        room.close()
    }
}

/**
 * Whom a call in a room is with: its title, its picture and its peer all follow [other]. One look for the call as it opens and for the
 * question that names it before there is one ([MatrixCallTitles]).
 */
private class CallWith(
    val info: RoomInfo,
    /** The chat of a call with assistants alone; null for one with people. */
    val chat: SpiralAssistantChat?,
    /** The call's translation, which says whom a call with assistants is with. */
    val translation: SpiralCallTranslation,
    /** The one person or assistant; null in a group, and where nobody is known. */
    val other: MatrixUser?,
) {
    /** Null for a chat without a name. */
    val title: String? get() = other?.displayName ?: info.name ?: other?.userId?.value
}

/** [named]: whom the member hint names. [ownIdentity] and [isEncrypted] are the translation's own: neither tells whom the call is with. */
private fun SpiralCallTranslations.callWith(
    room: BaseRoom,
    ownUserId: SessionId,
    scope: CallScope,
    named: List<String>,
    ownAgents: SpiralOwnAgents,
    ownIdentity: String,
    isEncrypted: Boolean,
): CallWith {
    val info = room.roomInfoFlow.value
    val others = info.heroes.filter { it.userId != ownUserId }
    val isWithAssistants = scope == CallScope.ASSISTANT
    val chat = if (isWithAssistants) assistantChat(named, room.membersStateFlow.value, info) else null
    val translation = start(
        SpiralTranslatedCall(ownUserId = ownUserId, ownIdentity = ownIdentity, isEncrypted = isEncrypted, chat = chat, ownAgents = ownAgents)
    )
    // Beside somebody else's assistant my own is only a helper: whom the call is with is Rust's to say
    val other = if (isWithAssistants) {
        translation.party.agents.singleOrNull()?.let { agent -> others.firstOrNull { it.userId.value == agent } }
    } else {
        others.singleOrNull().takeIf { info.isDm }
    }
    return CallWith(info, chat, translation, other)
}

/** My own agents as this phone knows them before a call reads their list. */
private suspend fun OwnAgentsOfAccounts.keptOf(client: MatrixClient): SpiralOwnAgents =
    of(client).known()?.let(SpiralOwnAgents::Kept) ?: SpiralOwnAgents.NotRead

/** Whom a call would be with, before there is one: the title its screen would have. */
fun interface CallTitles {
    /** Null for a chat without a name, and where the account or the chat can't be read. */
    suspend fun of(sessionId: SessionId, roomId: RoomId): String?
}

@ContributesBinding(AppScope::class)
class MatrixCallTitles(
    private val matrixClientProvider: MatrixClientProvider,
    private val callTranslations: SpiralCallTranslations,
    private val ownAgents: OwnAgentsOfAccounts,
) : CallTitles {
    override suspend fun of(sessionId: SessionId, roomId: RoomId): String? = runCatchingExceptions {
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return@runCatchingExceptions null
        client.getRoom(roomId)?.use { room ->
            val hinted = room.hintedMembers(sessionId, wait = ASKED_MEMBERS_READ_TIMEOUT)
            val scope = callShape(room.info(), hinted.activeAgents, sessionId).scope
            // Nothing of the translation is kept: there is no call
            callTranslations.callWith(room, sessionId, scope, hinted.named, ownAgents.keptOf(client), ownIdentity = "", isEncrypted = true).title
        }
    }
        .onFailure { Timber.w("The name of a chat to call couldn't be read: %s", it.javaClass.simpleName) }
        .getOrNull()
}

/** A call's session, opened on its room, with what its screen calls it. */
class OpenedCall(
    val session: CallSession,
    val title: String,
    val avatarUrl: String?,
    val scope: CallScope,
    val isRoomEncrypted: Boolean,
    /** A DM's other person, a person or an assistant; null in a group. For the call log's row and its redial (T3). */
    val peer: UserId? = null,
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

/** The room's member hint and members, as a call reads them when it opens. */
private class HintedMembers(
    /** Whom the hint names; nobody when it couldn't be read. */
    val named: List<String>,
    /** How many of this server's agents it names have joined. */
    val activeAgents: Int,
)

/**
 * Whom the room's member hint names, and how many of the joined members are this server's agents among them ([activeAgentHints]). Whoever may
 * write the hint can name agents that never joined, and the SDK counts a hinted user with no member event as active, so its count is not trusted:
 * when the hint names one of our agents, the room's members are read (the room was just opened, so nothing has read them yet) and only the
 * joined hinted agents count. A read that fails or passes [wait] still leaves the stored members it published, used when
 * they hold every joined member. Without them a group counts none and a DM the SDK's count ([activeAgentHints]). A hint that can't be
 * read leaves nobody out, as before the hint: an agent then counts towards the ring limit (a ring too few, never a failed call), and the
 * scope still knows it by its id.
 */
private suspend fun BaseRoom.hintedMembers(ownUserId: SessionId, wait: Duration = MEMBERS_READ_TIMEOUT): HintedMembers {
    val hint = spiral.memberHint().getOrElse {
        Timber.w("The room's member hint couldn't be read: %s", it.javaClass.simpleName)
        return HintedMembers(emptyList(), activeAgents = 0)
    }
    if (hint.serviceMembers.none { isAgent(it, ownUserId.value) }) return HintedMembers(hint.serviceMembers, activeAgents = 0)
    withTimeoutOrNull(wait) { runCatchingExceptions { updateMembers() } }
    val joined = membersStateFlow.value.allJoined(info())
    if (joined == null) Timber.w("The room's members couldn't be read for the call; its hinted agents are counted without them")
    val active = activeAgentHints(info().isDm, hint.serviceMembers, hint.activeServiceMembersCount.toInt(), joined, ownUserId.value)
    return HintedMembers(hint.serviceMembers, active)
}

/** The user IDs of everybody who joined; null while they aren't all loaded, never a part of them. */
private fun RoomMembersState.allJoined(info: RoomInfo): List<String>? = roomMembers()
    ?.filter { it.membership == RoomMembershipState.JOIN }
    ?.map { it.userId.value }
    ?.takeIf { it.isNotEmpty() && it.size >= info.joinedMembersCount }

/** Who is in the chat of a call with assistants alone: whom the call is with is Rust's to tell from it. [named]: whom the member hint names. */
private fun assistantChat(named: List<String>, members: RoomMembersState, info: RoomInfo) =
    SpiralAssistantChat(joined = members.allJoined(info), hinted = (named + info.heroes.map { it.userId.value }).distinct())

/** That chat with each change of who is in it; the members are read again whenever somebody joined or left. */
private fun BaseRoom.assistantChats(named: List<String>): Flow<SpiralAssistantChat> = channelFlow {
    launch {
        roomInfoFlow.map { it.joinedMembersCount }.distinctUntilChanged().collectLatest { runCatchingExceptions { updateMembers() } }
    }
    combine(membersStateFlow, roomInfoFlow) { members, info -> assistantChat(named, members, info) }.distinctUntilChanged().collect(::send)
}

/** How long a call waits for the room's members before it counts its hinted agents without them (iOS waits as long, `ambiguousMembersWait`). */
private val MEMBERS_READ_TIMEOUT = 5.seconds

/** The same for the question before a call, which somebody waits for: it names the chat by the members this phone has. */
private val ASKED_MEMBERS_READ_TIMEOUT = 500.milliseconds

/** How long a call's start waits for the server to say a room's unknown encryption (iOS `encryptionStateWait`). */
internal val ENCRYPTION_STATE_WAIT = 1.5.seconds

/**
 * Whether a call starting now in this room is encrypted, on every way a call starts, answers included (iOS `encryptionStateForCall`,
 * 1.0.5): the room's as known, at no wait; else the server's answer, for at most [wait], since the request can retry for minutes
 * on a stalled network while the call already shows. Still unknown then, or the ask failed, the call is encrypted (fail closed):
 * it never publishes or plays clear media on a guess. A room truly unencrypted stays so, or its peers couldn't hear the call.
 */
internal suspend fun BaseRoom.isCallEncrypted(wait: Duration = ENCRYPTION_STATE_WAIT): Boolean {
    info().isEncrypted?.let { return it }
    val resolved = withTimeoutOrNull(wait) { getUpdatedIsEncrypted() }?.getOrNull()
    if (resolved == null) Timber.w("The room's encryption wasn't known within %s; the call is encrypted", wait)
    return resolved ?: true
}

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
    private val callRules: SpiralCallRules,
    private val callLanguages: CallLanguages,
    private val callTranslations: SpiralCallTranslations,
    private val callAssistants: CallAssistantsFactory,
    private val ownAgents: OwnAgentsOfAccounts,
) : CallSessions {
    override suspend fun open(id: String, sessionId: SessionId, roomId: RoomId, media: CallMedia, isAnswer: Boolean, scope: CoroutineScope): OpenedCall? {
        val matrixClient = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return null
        val room = matrixClient.getRoom(roomId) ?: return null
        var rtc: SpiralRtcSession? = null
        var isHandedOver = false
        try {
            rtc = room.spiral.createRtcSession().getOrElse {
                Timber.w("The call's MatrixRTC session couldn't be made: %s", it.javaClass.simpleName)
                return null
            }
            val hinted = room.hintedMembers(sessionId)
            val shape = callShape(room.info(), hinted.activeAgents, sessionId)
            val isEncrypted = room.isCallEncrypted()
            val call = CallParts(
                matrixClient,
                rtc,
                shape,
                hinted.named,
                isEncrypted,
                language = callLanguages.atJoin(),
                ownAgents = ownAgents.keptOf(matrixClient),
            )
            return openedCall(id, sessionId, roomId, media, isAnswer, scope, room, call).also { isHandedOver = true }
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
        parts: CallParts,
    ): OpenedCall {
        val (matrixClient, rtc, shape, named, isEncrypted) = parts
        val callScope = shape.scope
        val fresh = shape.freshCall
        val isWithAssistants = callScope == CallScope.ASSISTANT
        val with = callTranslations.callWith(room, sessionId, callScope, named, parts.ownAgents, rtc.ownIdentity, isEncrypted)
        val info = with.info
        val other = with.other
        val config = CallConfig(
            scope = callScope,
            media = media,
            isAnswer = isAnswer,
            isRoomEncrypted = isEncrypted,
            // The session asks Rust whether the start rings or joins the room's call (W7 § 3)
            hasRoomCall = info.hasRoomCall,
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
            isMediaUnencrypted = callRules::isMediaUnencrypted,
            startRings = { answer, participants -> callRules.startRings(answer, participants, sessionId) },
            translation = with.translation,
            appLanguage = callLanguages::appLanguage,
            language = parts.language,
            languages = callLanguages.follow(sessionId),
            speak = callLanguages::pick,
            ownAgents = parts.ownAgents,
            chat = with.chat,
            chats = if (isWithAssistants) room.assistantChats(named) else emptyFlow(),
            createAssistants = callAssistants.of(matrixClient, roomId, isWithAssistants),
        )
        return OpenedCall(
            session = session,
            title = with.title ?: roomId.value,
            avatarUrl = if (info.isDm) other?.avatarUrl ?: info.avatarUrl else info.avatarUrl,
            scope = callScope,
            isRoomEncrypted = config.isRoomEncrypted,
            peer = other?.userId,
            close = room::close,
            discardUnstarted = {
                rtc.close()
                room.close()
            },
        )
    }
}

/** What a call is opened with: its MatrixRTC session, its shape, its encryption, and the person's language to join with (W8 § 3.5). */
private data class CallParts(
    val matrixClient: MatrixClient,
    val rtc: SpiralRtcSession,
    val shape: CallShape,
    /** Whom the room's member hint names. */
    val named: List<String>,
    val isEncrypted: Boolean,
    val language: CallLanguage,
    /** My own agents as this phone knows them before the call reads their list. */
    val ownAgents: SpiralOwnAgents,
)
