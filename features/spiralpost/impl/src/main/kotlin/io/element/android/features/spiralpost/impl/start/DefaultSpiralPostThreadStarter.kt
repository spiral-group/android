/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.start

import android.content.Context
import androidx.annotation.StringRes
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
import io.element.android.features.startchat.api.AgentChatAnswer
import io.element.android.features.startchat.api.AgentChatLookup
import io.element.android.features.startchat.api.AgentChatNotGivenBackException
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
import io.element.android.libraries.matrix.api.spiral.events.sendLogDescription
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedSeed
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOriginCheck
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRequestMember
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedRefusedException
import io.element.android.libraries.spiral.strings.SpiralLanguage
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.people.SpiralAgentId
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
    private val message: AgentChatLookup,
) : SpiralPostThreadStarter {
    override suspend fun start(
        agent: UserId,
        room: BaseRoom,
        openers: SpiralThreadOpeners,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralThreadStart {
        // The seed goes out built from exactly the body that was checked, its code packed before anything else
        val checked = openers.seed?.let { seed ->
            val body = seedBody(seed)
            when (val packed = packSeed(seed, body)) {
                is SeedPacking.Packed -> CheckedSeed(seed, body, packed.seed)
                is SeedPacking.Refused -> return packed.start
            }
        }
        val dm = when (val found = directRoom(agent)) {
            is AgentDm.Joined -> found.room
            // Nothing is uploaded for a DM that is still an invite: the person's accept comes first (ADR-0017)
            is AgentDm.Invited -> return SpiralThreadStart.AcceptInvite(found.roomId)
            is AgentDm.NotGiven -> return SpiralThreadStart.DmNotGiven(found.messageResId, found.canRetry)
            AgentDm.None -> return SpiralThreadStart.Failed
        }
        return dm.use {
            // The room's people are read before anything goes up: a roster that can't be read stops the start with no file left behind
            val members = requestMembers(room) ?: return@use SpiralThreadStart.Failed
            // The seed's code goes up only once the DM is joined, and before anything is said in it: a stop here leaves a file nobody
            // names, never a root without its seed (iOS `b2ef7db01a`)
            val filed = checked?.let { FiledSeed(it, uploadSeed(it.packed) ?: return@use SpiralThreadStart.CodeNotSent) }
            start(dm, room, members, openers, filed, sheet)
        }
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
            // The card's own line: no retry brings the file back (D10, iOS `58681e9661`)
            SpiralArtifactOutcome.NotFound -> {
                Timber.w("The file of a post to change is gone from the server")
                return SpiralChangeStart.FileGone
            }
            SpiralArtifactOutcome.Refused, is SpiralArtifactOutcome.TooLarge, SpiralArtifactOutcome.Unavailable -> {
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
            SpiralThreadStart.CodeNotSent -> SpiralChangeStart.CodeNotSent
            SpiralThreadStart.NotNow -> SpiralChangeStart.NotNow
            is SpiralThreadStart.AcceptInvite -> SpiralChangeStart.AcceptInvite(start.dmRoomId)
            is SpiralThreadStart.DmNotGiven -> SpiralChangeStart.DmNotGiven(start.messageResId, start.canRetry)
            SpiralThreadStart.Failed -> SpiralChangeStart.Failed
        }
    }

    private suspend fun start(
        dm: JoinedRoom,
        room: BaseRoom,
        members: List<SpiralRequestMember>,
        openers: SpiralThreadOpeners,
        seed: FiledSeed?,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralThreadStart {
        val roomName = nameOf(room)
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
                Timber.w("A generation thread's root couldn't be sent: ${sent.cause.sendLogDescription}")
                return SpiralThreadStart.Failed
            }
        }
        // The live post first, then the code: a seed the agent has to repair is then repaired knowing the post was played (iOS § 5.55)
        val marker = openers.editing?.let { markerContent(it, rootId) }
        val seedContent = seed?.let { (checked, file) ->
            runCatchingExceptions {
                artifacts.seedContent(
                    threadRoot = rootId.value,
                    inReplyTo = rootId.value,
                    body = checked.body,
                    title = checked.seed.title,
                    aspect = checked.seed.aspect,
                    sha256 = checked.packed.sha256,
                    fileJson = file.fileJson,
                    ownServer = file.ownServer,
                    asks = checked.seed.asks,
                )
            }.getOrNull()
        }
        val isSeedRefused = seed != null && seedContent == null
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

    /** What packing a seed came to: its code packed, or the start that says why nothing goes. */
    private sealed interface SeedPacking {
        class Packed(val seed: SpiralPackedSeed) : SeedPacking

        class Refused(val start: SpiralThreadStart) : SeedPacking
    }

    /**
     * [seed]'s code packed for its file (`spiral_post_seed_pack`), once Rust will write a seed of its words on any root and with any file
     * (`spiral_post_seed_check`, with exactly the words its message will carry): before anything is uploaded or sent, the DM included, so a
     * seed that can't go leaves nothing behind (iOS `packSeed`). Its code past what a seed carries, or its words past an encrypted event,
     * is too large; no code is code that doesn't go.
     */
    private fun packSeed(seed: SpiralSeed, body: String): SeedPacking {
        val packed = runCatchingExceptions { artifacts.seedPack(seed.source).getOrThrow() }.getOrElse {
            if (it is CancellationException) throw it
            val refusal = (it as? SpiralSeedRefusedException)?.refusal ?: run {
                Timber.w("The SDK failed to pack a thread's seed: ${it.javaClass.simpleName}")
                return SeedPacking.Refused(SpiralThreadStart.Failed)
            }
            return SeedPacking.Refused(refusedStart(refusal))
        }
        val refusal = runCatchingExceptions { artifacts.seedCheck(body, seed.title, seed.aspect, seed.asks) }.getOrElse {
            Timber.w("The SDK failed to check a thread's seed: ${it.javaClass.simpleName}")
            return SeedPacking.Refused(SpiralThreadStart.Failed)
        }
        return refusal?.let { SeedPacking.Refused(refusedStart(it)) } ?: SeedPacking.Packed(packed)
    }

    /** What the person is told of a seed Rust refused before anything went. The log names the case and a size, never the code. */
    private fun refusedStart(refusal: SpiralSeedRefusal): SpiralThreadStart = when (refusal) {
        is SpiralSeedRefusal.SourceTooLarge -> {
            Timber.w("A thread's code is ${refusal.byteCount} bytes, past what a seed carries; nothing sent")
            SpiralThreadStart.TooLarge
        }
        SpiralSeedRefusal.TooLarge -> {
            Timber.w("A thread's seed is too large for an encrypted event; nothing sent")
            SpiralThreadStart.TooLarge
        }
        SpiralSeedRefusal.NoCode, SpiralSeedRefusal.BadFile -> {
            Timber.w("A thread's seed was refused before sending: $refusal")
            SpiralThreadStart.CodeNotSent
        }
    }

    /**
     * The seed's packed code uploaded as an encrypted file, as a post's is, and checked as the seed will name it
     * (`spiral_post_seed_file_check`, on the server of the session's user ID, never the homeserver URL's host). None when it didn't go.
     */
    private suspend fun uploadSeed(packed: SpiralPackedSeed): SeedFile? {
        val ownServer = client.spiral.ownServerName().getOrElse {
            Timber.w("The session's server name couldn't be read for a seed's file: ${it.javaClass.simpleName}; nothing sent")
            return null
        }
        val upload = client.spiral.uploadEncryptedMedia(packed.packed).getOrElse {
            Timber.w("A seed's file didn't upload: ${it.javaClass.simpleName}; nothing sent")
            return null
        }
        val refusal = runCatchingExceptions { artifacts.seedFileCheck(upload.fileJson, ownServer) }.getOrElse {
            Timber.w("The SDK failed to check a seed's file: ${it.javaClass.simpleName}; nothing sent")
            return null
        }
        if (refusal != null) {
            Timber.w("A seed's file was refused: $refusal; nothing sent")
            return null
        }
        return SeedFile(fileJson = upload.fileJson, ownServer = ownServer)
    }

    private fun seedBody(seed: SpiralSeed): String = stringProvider.getString(SpiralStrings.screen_room_interactive_post_seed, seed.title)

    /** A seed, the body [packSeed] checked and its packed code: what its message is built from. */
    private class CheckedSeed(val seed: SpiralSeed, val body: String, val packed: SpiralPackedSeed)

    /** The seed's code uploaded: its `EncryptedFile` (its key inside: never logged) and the server it is named on. */
    private class SeedFile(val fileJson: String, val ownServer: String) {
        override fun toString(): String = "SeedFile"
    }

    /** A checked seed and its uploaded file. */
    private data class FiledSeed(val checked: CheckedSeed, val file: SeedFile)

    /** The person's DM with an agent, as a thread's start finds it. */
    private sealed interface AgentDm {
        class Joined(val room: JoinedRoom) : AgentDm

        /** Still an invite: only the person's own accept joins it (ADR-0017). */
        data class Invited(val roomId: RoomId) : AgentDm

        /** The platform didn't give it back; [messageResId] says why, as «Message» says it, and [canRetry] whether a retry can help. */
        data class NotGiven(@StringRes val messageResId: Int, val canRetry: Boolean) : AgentDm

        /** None to start in: what went wrong is logged. */
        data object None : AgentDm
    }

    /**
     * The person's DM with their own [agent]: the room «Message» opens (iOS `OwnAgentDM.postThreadDM`), the owner DM its read model names
     * included, given back by the platform when the device has none or the person left or deleted it, never one made here, not even for an
     * agent the store can't place. Written into only once joined; still an invite, or one the platform has just sent, it is left to the
     * person's own accept (ADR-0017); any other room fails.
     */
    private suspend fun directRoom(agent: UserId): AgentDm {
        // The platform's «invite» is enough: the post only opens the invite for the person's accept (iOS postThreadDM)
        val answer = message.find(agent, waitsForAnInvite = false)
        val dmId = when (answer) {
            is AgentChatAnswer.Open -> answer.roomId
            is AgentChatAnswer.Failed -> {
                val notGiven = answer.error as? AgentChatNotGivenBackException
                Timber.w("No DM with the agent for a thread's start: ${answer.error.javaClass.simpleName}")
                return notGiven?.let { AgentDm.NotGiven(it.messageResId, it.canRetry) } ?: AgentDm.None
            }
            // Not an agent of the person's by the store: Message's own way, a joined DM on the device and never a new one. A failed read is
            // logged as the failure it is; the start fails either way, as no DM can be named
            null -> client.findDM(agent).fold(
                onSuccess = { it },
                onFailure = { error ->
                    Timber.e("Reading the device's DM with the agent failed for a thread's start: ${error.javaClass.simpleName}")
                    return AgentDm.None
                },
            ) ?: run {
                Timber.w("Message found no DM with the agent for a thread's start")
                return AgentDm.None
            }
        }
        // The platform's answer first, as iOS's postThreadDM: on a slow connection the sync may bring the invite only later, and the device
        // still holds the room as the person left it (joined, when they left on another device), or not at all once they deleted it
        if (answer?.isPlatformInvite == true) {
            Timber.i("The platform invited the person to their agent's DM again; opening it to accept")
            return AgentDm.Invited(dmId)
        }
        client.getJoinedRoom(dmId)?.let { return AgentDm.Joined(it) }
        val membership = client.getRoomInfo(dmId).getOrNull()?.currentUserMembership
        if (membership == CurrentUserMembership.INVITED) return AgentDm.Invited(dmId)
        Timber.w("The DM with the agent is neither joined nor an invite on the device: $membership")
        return AgentDm.None
    }

    /** The room's people as a thread's root names them, or none when they couldn't be read ([people]). */
    private suspend fun requestMembers(room: BaseRoom): List<SpiralRequestMember>? =
        people(room)?.map { SpiralRequestMember(userId = it.userId.value, name = it.disambiguatedDisplayName) } ?: run {
            Timber.w("A room's people couldn't be read for a thread's root")
            null
        }

    /**
     * The room's people as the room says them, in the roster's order: joined, and not a service member by the room's member hint, which
     * only the room knows. Everything else is the crate's (spiral.30): it drops this server's agents, puts the requester first and the rest
     * by MXID, and stops at 100 or at the content's budget; the app neither sorts, filters nor caps on top. None when the roster in hand has
     * at most one person and its load failed or didn't land within [ROSTER_WAIT] ([SpiralRoster]): a root naming only whoever was cached
     * would make a post for the wrong people. People are counted as iOS's `requestMembers` counts them (`SpiralAppPostSession.people`):
     * an invited guest, a service member or this server's agent in hand is no reason to skip the load.
     */
    private suspend fun people(room: BaseRoom): List<RoomMember>? {
        val inHand = room.membersStateFlow.value.roomMembers().orEmpty()
        val ownUserId = room.sessionId.value
        val peopleInHand = inHand.count { it.isJoinedPerson() && !SpiralAgentId.isLocalAgent(it.userId.value, ownUserId) }
        val roster = if (peopleInHand <= 1) SpiralRoster.load(room, ROSTER_WAIT) ?: return null else inHand
        return roster.filter { it.isJoinedPerson() }
    }

    private fun RoomMember.isJoinedPerson() = membership == RoomMembershipState.JOIN && !isServiceMember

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
                Timber.w("A thread's opening message didn't send: ${it.sendLogDescription}")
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
