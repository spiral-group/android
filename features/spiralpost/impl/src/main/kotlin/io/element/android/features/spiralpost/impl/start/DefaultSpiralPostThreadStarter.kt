/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.start

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.mutableStateOf
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralpost.api.SpiralAppArtifactStore
import io.element.android.features.spiralpost.api.SpiralArtifactOutcome
import io.element.android.features.spiralpost.api.SpiralChangeRequest
import io.element.android.features.spiralpost.api.SpiralChangeStart
import io.element.android.features.spiralpost.api.SpiralEditing
import io.element.android.features.spiralpost.api.SpiralOpenerNotice
import io.element.android.features.spiralpost.api.SpiralPostThreadStarter
import io.element.android.features.spiralpost.api.SpiralSeed
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.features.spiralpost.impl.drafts.SpiralSent
import io.element.android.features.spiralpost.impl.drafts.sendThroughRefusals
import io.element.android.features.spiralpost.impl.session.SpiralRoster
import io.element.android.features.startchat.api.AgentChatNotGivenBackException
import io.element.android.features.startchat.api.StartDMAction
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.api.spiral.events.SpiralRelationType
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOriginCheck
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRequestMember
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedCheck
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spiral.strings.SpiralLanguage
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.toolbox.api.strings.StringProvider
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

/** The app's language, as a thread's root names it. */
fun interface SpiralAppLanguage {
    fun current(): String
}

@ContributesBinding(SessionScope::class)
class DefaultSpiralAppLanguage(@ApplicationContext private val context: Context) : SpiralAppLanguage {
    override fun current(): String = SpiralLanguage.of(context)
}

/**
 * [SpiralPostThreadStarter] (I6 § 2.2, § 2.8; iOS `presentInteractivePostThread`, `presentInteractivePostEditor`). Every content is the
 * posts crate's (`spiral_post_request_content`, `_seed_content`, `_thread_text`, `spiral_live_post_marker_content`); the app picks the DM,
 * the room's people and the words. The log names what failed, never a name, a title or code.
 */
@ContributesBinding(SessionScope::class)
class DefaultSpiralPostThreadStarter(
    private val client: MatrixClient,
    private val artifacts: SpiralPostArtifacts,
    private val artifactStore: SpiralAppArtifactStore,
    private val stringProvider: StringProvider,
    private val language: SpiralAppLanguage,
    private val message: StartDMAction,
) : SpiralPostThreadStarter {
    override suspend fun start(
        agent: UserId,
        room: BaseRoom,
        openers: SpiralThreadOpeners,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralThreadStart {
        // The seed goes out built from exactly the body that was checked
        val checked = openers.seed?.let { seed ->
            val body = seedBody(seed)
            refusedSeed(seed, body)?.let { return it }
            CheckedSeed(seed, body)
        }
        val dm = when (val found = directRoom(agent)) {
            is AgentDm.Joined -> found.room
            is AgentDm.Invited -> return SpiralThreadStart.AcceptInvite(found.roomId)
            is AgentDm.NotGiven -> return SpiralThreadStart.DmNotGiven(found.messageResId)
            AgentDm.None -> return SpiralThreadStart.Failed
        }
        return dm.use { start(dm, room, openers, checked, sheet) }
    }

    override suspend fun change(
        post: SpiralChangeRequest,
        room: BaseRoom,
        personalAgents: suspend () -> Result<List<UserId>>,
        agentDms: suspend () -> Result<List<SpiralPostAgentDm>>,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralChangeStart {
        val artifact = when (val outcome = artifactStore.artifact(post.sha256, post.source)) {
            is SpiralArtifactOutcome.Fetched -> outcome.artifact
            else -> {
                Timber.w("The artifact of a post to change couldn't be loaded: $outcome")
                return SpiralChangeStart.Failed
            }
        }
        val roomName = nameOf(room)
        val editing = SpiralEditing(roomId = room.roomId, eventId = post.eventId, roomName = roomName, title = post.title)
        val withoutOrigin = suspend {
            val agents = readAgents(personalAgents)
            changeWithoutOrigin(artifact.source, artifact.isCompiled, artifact.manifest.aspect, editing, room, agents, sheet)
        }
        val origin = artifact.manifest.origin ?: return withoutOrigin()
        // Rust decides what the manifest's origin is (decided once, in Rust): the app only gathers what it holds and acts on the answer
        val dms = agentDms().getOrElse {
            if (it is CancellationException) throw it
            Timber.w("The person's agent DMs couldn't be read to change a post: ${it.javaClass.simpleName}")
            return SpiralChangeStart.Failed
        }
        // A room the person isn't in is no DM of theirs and holds no root: the path of a post without an origin, as on iOS
        val originRoom = runCatchingExceptions { RoomId(origin.roomId) }.getOrNull()?.let { client.getJoinedRoom(it) } ?: return withoutOrigin()
        val opened = originRoom.use {
            val rootEvent = when (val read = readRoot(originRoom, origin.threadRootEventId)) {
                is RootRead.Event -> read.json
                RootRead.NoAnswer -> null
                // A definite answer: no such root, so no thread of the person's to open
                RootRead.NoSuchRoot -> return@use null
            }
            when (artifacts.originCheck(origin, dms, rootEvent, client.sessionId.value)) {
                SpiralPostOriginCheck.Thread -> openOrigin(originRoom, origin.threadRootEventId, editing)
                SpiralPostOriginCheck.RootNotAtHand -> openOrigin(originRoom, origin.threadRootEventId, editing = null)
                SpiralPostOriginCheck.NotThread -> null
            }
        }
        if (opened != null) return opened
        Timber.i("A post's origin is not its generation thread: changed as a post without one")
        return withoutOrigin()
    }

    /** The person's agents, or none when they couldn't be read: a failure, never "no agents". */
    private suspend fun readAgents(personalAgents: suspend () -> Result<List<UserId>>): List<UserId>? = personalAgents().getOrElse {
        if (it is CancellationException) throw it
        Timber.w("The person's agents couldn't be read to change a post: ${it.javaClass.simpleName}")
        null
    }

    /** What reading an origin's thread root from its room said. */
    private sealed interface RootRead {
        /** The SDK's raw event, decrypted when it could be. */
        class Event(val json: String) : RootRead

        /** A definite answer: the server has no such event (`M_NOT_FOUND`), or its id is one that doesn't parse. */
        data object NoSuchRoot : RootRead

        /** No answer (offline, a timeout, a server error): nothing is known of the root, and Rust answers `RootNotAtHand`. */
        data object NoAnswer : RootRead
    }

    /**
     * The origin's root [threadRoot], read from [originRoom]. iOS does the same (`SpiralRawEventError`, `e00b920e09`): a root that doesn't
     * exist is no origin, not one out of reach, else a made-up `thread_root` in the person's real agent DM would open a thread on nothing
     * and the change would go out as a reply to it. Typing the root read as a Rust input, so both apps stop matching the SDK's errors, is
     * the plan's follow-up.
     */
    private suspend fun readRoot(originRoom: BaseRoom, threadRoot: String): RootRead {
        val rootId = runCatchingExceptions { EventId(threadRoot) }.getOrElse { return RootRead.NoSuchRoot }
        return originRoom.spiral.events.loadOrFetchEventWithRelations(rootId, SpiralRelationType.REPLACEMENT).fold(
            onSuccess = { RootRead.Event(it.eventJson) },
            onFailure = {
                if (it is CancellationException) throw it
                if (it.isNoSuchEvent()) {
                    Timber.i("The root of a post's origin doesn't exist")
                    RootRead.NoSuchRoot
                } else {
                    Timber.w("The root of a post's origin couldn't be read: ${it.javaClass.simpleName}")
                    RootRead.NoAnswer
                }
            },
        )
    }

    /** Opens the origin's thread [threadRoot], with the Editing marker of [editing] first when there is one. */
    private suspend fun openOrigin(originRoom: JoinedRoom, threadRoot: String, editing: SpiralEditing?): SpiralChangeStart {
        val root = runCatchingExceptions { EventId(threadRoot) }.getOrElse { return SpiralChangeStart.Failed }
        if (editing != null) {
            // As iOS: the marker goes, or is logged; the thread opens either way
            sendOpeners(originRoom, listOfNotNull(markerContent(editing, root)))
        }
        return SpiralChangeStart.Opened(SpiralThreadStart.Opened(dmRoomId = originRoom.roomId, threadRoot = root, notice = null))
    }

    private suspend fun changeWithoutOrigin(
        module: ByteArray,
        isCompiled: Boolean,
        aspect: String,
        editing: SpiralEditing,
        room: BaseRoom,
        agents: List<UserId>?,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralChangeStart {
        agents ?: return SpiralChangeStart.Failed
        val agent = agents.singleOrNull() ?: return SpiralChangeStart.NoOrigin
        // A compiled catalogue template's code is the catalogue's (I7, P4), not its bytes
        if (isCompiled) {
            Timber.w("A compiled post without an origin can't be seeded from its own bytes")
            return SpiralChangeStart.Failed
        }
        val source = runCatchingExceptions { module.decodeToString(throwOnInvalidSequence = true) }.getOrElse { return SpiralChangeStart.Failed }
        val seed = SpiralSeed(title = editing.title, aspect = aspect, source = source)
        return when (val start = start(agent, room, SpiralThreadOpeners(editing = editing, seed = seed), sheet)) {
            is SpiralThreadStart.Opened -> SpiralChangeStart.Opened(start)
            SpiralThreadStart.TooLarge -> SpiralChangeStart.TooLarge
            SpiralThreadStart.NotNow -> SpiralChangeStart.NotNow
            is SpiralThreadStart.AcceptInvite -> SpiralChangeStart.AcceptInvite(start.dmRoomId)
            is SpiralThreadStart.DmNotGiven -> SpiralChangeStart.DmNotGiven(start.messageResId)
            SpiralThreadStart.Failed -> SpiralChangeStart.Failed
        }
    }

    private suspend fun start(
        dm: JoinedRoom,
        room: BaseRoom,
        openers: SpiralThreadOpeners,
        checked: CheckedSeed?,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralThreadStart {
        val roomName = nameOf(room)
        val members = people(room)?.map { SpiralRequestMember(userId = it.userId.value, name = it.disambiguatedDisplayName) } ?: run {
            Timber.w("A room's people couldn't be read for a thread's root")
            return SpiralThreadStart.Failed
        }
        val body = stringProvider.getString(SpiralStrings.screen_room_interactive_post_request_body, roomName)
        val own = client.sessionId.value
        val root = runCatchingExceptions { artifacts.requestContent(body, room.roomId.value, roomName, members, language.current(), own) }.getOrNull()
        if (root == null) {
            Timber.w("The SDK wrote no thread root")
            return SpiralThreadStart.Failed
        }
        val rootId = when (val sent = sendThroughRefusals(dm, sheet) { dm.spiral.events.sendRaw(ROOM_MESSAGE, root) }) {
            is SpiralSent.Sent -> sent.eventId
            SpiralSent.NotNow -> return SpiralThreadStart.NotNow
            is SpiralSent.Failed -> {
                Timber.w("A generation thread's root couldn't be sent: ${sent.cause.javaClass.simpleName}")
                return SpiralThreadStart.Failed
            }
        }
        // The live post first, then the code: a seed the agent has to repair is then repaired knowing the post was played (iOS § 5.55)
        val marker = openers.editing?.let { markerContent(it, rootId) }
        val seedContent = checked?.let { (seed, body) ->
            runCatchingExceptions {
                artifacts.seedContent(rootId.value, rootId.value, body, seed.title, seed.aspect, seed.source, seed.asks)
            }.getOrNull()
        }
        val isSeedRefused = checked != null && seedContent == null
        if (isSeedRefused) Timber.w("The SDK refused a thread's seed")
        val isPostSent = sendOpeners(dm, listOfNotNull(marker, seedContent)) && !isSeedRefused
        val words = openers.words?.let { runCatchingExceptions { artifacts.threadText(rootId.value, rootId.value, it) }.getOrNull() }
        val isWordsSent = sendOpeners(dm, listOfNotNull(words))
        val notice = when {
            !isPostSent -> SpiralOpenerNotice.CodeNotSent
            !isWordsSent -> SpiralOpenerNotice.DescriptionNotSent
            else -> null
        }
        return SpiralThreadStart.Opened(dmRoomId = dm.roomId, threadRoot = rootId, notice = notice)
    }

    /**
     * [seed] checked with exactly what its message will carry, before anything goes, the DM included (decided in Rust,
     * `spiral_post_seed_check`): one too large for an encrypted event would leave an empty root behind. None when it may go on; a seed
     * with no code goes on as before and is refused after the root ([SpiralOpenerNotice.CodeNotSent]).
     */
    private fun refusedSeed(seed: SpiralSeed, body: String): SpiralThreadStart? {
        val check = runCatchingExceptions { artifacts.seedCheck(body, seed.title, seed.aspect, seed.source, seed.asks) }.getOrElse {
            Timber.w("The SDK failed to check a thread's seed: ${it.javaClass.simpleName}")
            return SpiralThreadStart.Failed
        }
        return when (check) {
            SpiralSeedCheck.TooLarge -> {
                Timber.w("A thread's seed is too large for an encrypted event; nothing sent")
                SpiralThreadStart.TooLarge
            }
            SpiralSeedCheck.Ok, SpiralSeedCheck.NoCode -> null
        }
    }

    private fun seedBody(seed: SpiralSeed): String = stringProvider.getString(SpiralStrings.screen_room_interactive_post_seed, seed.title)

    /** A seed and the body [refusedSeed] let through: what its message is built from. */
    private data class CheckedSeed(val seed: SpiralSeed, val body: String)

    /** The person's DM with an agent, as a thread's start finds it. */
    private sealed interface AgentDm {
        class Joined(val room: JoinedRoom) : AgentDm

        /** Still an invite: only the person's own accept joins it (ADR-0017). */
        data class Invited(val roomId: RoomId) : AgentDm

        /** The platform didn't give it back; [messageResId] says why, as «Message» says it. */
        data class NotGiven(@StringRes val messageResId: Int) : AgentDm

        /** None to start in: what went wrong is logged. */
        data object None : AgentDm
    }

    /**
     * The person's DM with their own [agent]: the room «Message» opens (iOS `OwnAgentDM.postThreadDM`), the owner DM its read model names
     * included, given back by the platform when the device has none, never one made here, not even for an agent the store can't place.
     * Written into only once joined; still an invite, it is left to the person's own accept (ADR-0017); any other room fails.
     */
    private suspend fun directRoom(agent: UserId): AgentDm {
        val answer = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        message.execute(MatrixUser(agent), createIfDmDoesNotExist = false, actionState = answer)
        val dmId = when (val result = answer.value) {
            is AsyncAction.Success -> result.data
            is AsyncAction.Failure -> {
                val notGiven = result.error as? AgentChatNotGivenBackException
                Timber.w("No DM with the agent for a thread's start: ${result.error.javaClass.simpleName}")
                return notGiven?.let { AgentDm.NotGiven(it.messageResId) } ?: AgentDm.None
            }
            else -> {
                // A DM to confirm, which Message would make: never here
                Timber.w("Message found no DM with the agent for a thread's start: ${result.javaClass.simpleName}")
                return AgentDm.None
            }
        }
        client.getJoinedRoom(dmId)?.let { return AgentDm.Joined(it) }
        val membership = client.getRoomInfo(dmId).getOrNull()?.currentUserMembership
        if (membership == CurrentUserMembership.INVITED) return AgentDm.Invited(dmId)
        Timber.w("The DM with the agent is neither joined nor an invite on the device: $membership")
        return AgentDm.None
    }

    /**
     * The room's people as the room says them, in the roster's order: joined, and not a service member by the room's member hint, which
     * only the room knows. Everything else is the crate's (spiral.30): it drops this server's agents, puts the requester first and the rest
     * by MXID, and stops at 100 or at the content's budget; the app neither sorts, filters nor caps on top. None when the roster in hand is
     * at most one and its load failed or didn't land within [ROSTER_WAIT] ([SpiralRoster]): a root naming only whoever was cached would
     * make a post for the wrong people.
     */
    private suspend fun people(room: BaseRoom): List<RoomMember>? {
        val inHand = room.membersStateFlow.value.roomMembers().orEmpty()
        val roster = if (inHand.size <= 1) SpiralRoster.load(room, ROSTER_WAIT) ?: return null else inHand
        return roster.filter { it.membership == RoomMembershipState.JOIN && !it.isServiceMember }
    }

    private fun markerContent(editing: SpiralEditing, threadRoot: EventId): String? {
        val marker = SpiralLivePostMarker(roomId = editing.roomId.value, eventId = editing.eventId.value, roomName = editing.roomName)
        val body = stringProvider.getString(SpiralStrings.screen_room_interactive_post_marker_editing, editing.title, editing.roomName)
        return runCatchingExceptions { artifacts.livePostMarkerContent(marker, SpiralLivePostAction.Editing, body, threadRoot.value) }.getOrNull()
    }

    /** Each in order; false when one didn't go. The thread opens all the same. */
    private suspend fun sendOpeners(dm: BaseRoom, contents: List<String>): Boolean {
        var isComplete = true
        for (content in contents) {
            dm.spiral.events.sendRaw(ROOM_MESSAGE, content).onFailure {
                if (it is CancellationException) throw it
                Timber.w("A thread's opening message didn't send: ${it.javaClass.simpleName}")
                isComplete = false
            }
        }
        return isComplete
    }

    private fun nameOf(room: BaseRoom): String = room.info().name ?: room.roomId.value

    private companion object {
        const val ROOM_MESSAGE = "m.room.message"

        // The person is waiting under «Starting chat…» (the room's SpiralPostStarts); a roster that takes longer is a start that failed,
        // never a post for fewer people
        val ROSTER_WAIT = 10.seconds
    }
}

/** What ruma's `EventId` parse refuses an id with: the SDK flattens it into `ClientError.Generic`, this name as its details (as iOS). */
private val ID_PARSE_ERRORS = setOf("Empty", "InvalidCharacters", "InvalidServerName", "MaximumLengthExceeded", "MissingColon", "MissingLeadingSigil")

/** Whether the SDK said the event doesn't exist: the server's `M_NOT_FOUND`, or an id the SDK refused to parse. */
internal fun Throwable.isNoSuchEvent(): Boolean = when (this) {
    is ClientException.MatrixApi -> kind == ErrorKind.NotFound
    is ClientException.Generic -> details in ID_PARSE_ERRORS
    else -> false
}
