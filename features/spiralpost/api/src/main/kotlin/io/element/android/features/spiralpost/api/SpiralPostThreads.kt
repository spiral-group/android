/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import androidx.annotation.StringRes
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Starts a generation thread with an agent (I6 § 2.2, iOS `presentInteractivePostThread`): the DM, the root naming the room the post is
 * for, then the openers in order (the editing marker, the seed, the person's words). The contents are the posts crate's. One per session;
 * I7's catalogue starts its threads here too.
 */
interface SpiralPostThreadStarter {
    /**
     * The thread for [agent], the person's own, for a post into [room]. It goes into the DM «Message» opens with the agent (iOS
     * `OwnAgentDM.postThreadDM`), joined: still an invite, or one the platform has just sent after the person left or deleted it, it is
     * [SpiralThreadStart.AcceptInvite], as only the person's own accept joins it; one the platform didn't give back is
     * [SpiralThreadStart.DmNotGiven]; any other room, or none, fails. No DM is ever made here.
     * [sheet] asks about a verified user's refusal; none fails such a send.
     */
    suspend fun start(
        agent: UserId,
        room: BaseRoom,
        openers: SpiralThreadOpeners,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralThreadStart

    /**
     * «Change» on the person's own post [post] in [room] (I6 § 2.8). Its artifact's `origin` is only a claim: the posts crate says whether
     * it is the person's generation thread with their agent (`spiral_post_origin_check`). One opens with the editing marker; one whose
     * root wasn't at hand opens with none; anything else, and a post with no origin, gets a new thread from the post's own module with
     * the one agent [personalAgents] reads; none or several is [SpiralChangeStart.NoOrigin]. [agentDms] are the person's own agents with
     * the DM each has with them, as their read models name it (SDK spiral.28): read only for a post with an origin; a failed read fails.
     */
    suspend fun change(
        post: SpiralChangeRequest,
        room: BaseRoom,
        personalAgents: suspend () -> Result<List<UserId>>,
        agentDms: suspend () -> Result<List<SpiralPostAgentDm>>,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralChangeStart
}

/**
 * What goes into a new thread after its root.
 *
 * @property editing the post being changed: an editing marker first.
 * @property seed the code to start from.
 * @property words the person's own words, last.
 */
data class SpiralThreadOpeners(
    val editing: SpiralEditing? = null,
    val seed: SpiralSeed? = null,
    val words: String? = null,
)

/** The post a thread changes: where it is, and its title for the marker. */
data class SpiralEditing(val roomId: RoomId, val eventId: EventId, val roomName: String, val title: String) {
    override fun toString(): String = "SpiralEditing($roomId, $eventId)"
}

/**
 * The code a thread starts from. Replaced by step 2 (RELEASE-1.0.4.md:110): the source travels as the artifact, and this type and
 * [SpiralPostThreadStarter.start] are the two places it changes.
 */
data class SpiralSeed(val title: String, val aspect: String, val source: String, val asks: String? = null) {
    override fun toString(): String = "SpiralSeed(${source.length} chars)"
}

/** The post «Change» was asked for. */
data class SpiralChangeRequest(val eventId: EventId, val title: String, val sha256: String, val source: MediaSource) {
    override fun toString(): String = "SpiralChangeRequest($eventId)"
}

sealed interface SpiralThreadStart {
    /** The thread exists and opens; [notice] says which opener didn't go. */
    data class Opened(val dmRoomId: RoomId, val threadRoot: EventId, val notice: SpiralOpenerNotice?) : SpiralThreadStart

    /** «Not now» on the resolve sheet for the root: nothing is said. */
    data object NotNow : SpiralThreadStart

    /** The seed's code or words are past what a thread carries (the SDK's seed pack and check): nothing was sent, the root neither. */
    data object TooLarge : SpiralThreadStart

    /**
     * The seed's code didn't go before anything was said: none to send, its file's upload failed, or the SDK refused the file. Nothing was
     * sent, the root neither (iOS `screenRoomInteractivePostCodeNotSent`, 1.0.5 large posts).
     */
    data object CodeNotSent : SpiralThreadStart

    /**
     * The person's DM with the agent, as its read model names it, is still an invite: nothing was sent. Its accept opens, the person's own
     * button (ADR-0017); accepted, the next start goes into it.
     */
    data class AcceptInvite(val dmRoomId: RoomId) : SpiralThreadStart

    /**
     * The platform didn't give the person their DM with the agent back: nothing was sent, and [messageResId] says why, as «Message».
     * [canRetry] is false where a retry now can't help (a paused agent, the platform's minute between new chats, a homeserver's refusal).
     */
    data class DmNotGiven(@StringRes val messageResId: Int, val canRetry: Boolean) : SpiralThreadStart

    /** The DM or the root failed: the error toast. */
    data object Failed : SpiralThreadStart
}

enum class SpiralOpenerNotice {
    /** The editing marker or the seed didn't go. */
    CodeNotSent,

    /** Only the person's words didn't go. */
    DescriptionNotSent,
}

sealed interface SpiralChangeStart {
    data class Opened(val start: SpiralThreadStart.Opened) : SpiralChangeStart

    /** No origin (or one that isn't the post's thread), and not exactly one agent to start a new thread with. */
    data object NoOrigin : SpiralChangeStart

    /** The post's code is too large to seed a new thread with: nothing was sent. */
    data object TooLarge : SpiralChangeStart

    /** The post's code didn't go before anything was said ([SpiralThreadStart.CodeNotSent]): nothing was sent. */
    data object CodeNotSent : SpiralChangeStart

    data object NotNow : SpiralChangeStart

    /** As [SpiralThreadStart.AcceptInvite]: the agent's DM is still an invite, and its accept opens. */
    data class AcceptInvite(val dmRoomId: RoomId) : SpiralChangeStart

    /** As [SpiralThreadStart.DmNotGiven]. */
    data class DmNotGiven(@StringRes val messageResId: Int, val canRetry: Boolean) : SpiralChangeStart

    /** The server no longer has the post's file (D10): the card's own line, as no retry brings it back. Nothing was asked or sent. */
    data object FileGone : SpiralChangeStart

    data object Failed : SpiralChangeStart
}

/**
 * Asks the person about a send into [room] that encryption refused for a verified user's devices or identity: the resolve sheet, naming
 * the user as [room] knows them.
 */
fun interface SpiralSendRefusalSheet {
    suspend fun ask(refusal: SpiralRawSendException, room: BaseRoom): SpiralRefusalAnswer

    /** The asker's questions about one refusal are over: a sheet kept up between its users may go. */
    fun finished() = Unit

    /**
     * Runs one asker's questions about one refusal, from its first [ask] to its [finished], alone on the sheet: another asker of the room
     * waits for it to end, so neither drops the other's question.
     */
    suspend fun <T> alone(block: suspend () -> T): T = block()

    /** The sheet was dismissed while a user agreed to was set aside: the asking ends there. Reset by [finished]. */
    val isDismissed: Boolean get() = false
}

/**
 * A post's content sent raw into a room through the resolve sheet (W9 § 3.3): a refusal for a verified user's devices or identity is put
 * to [SpiralSendRefusalSheet], as a draft's send puts it. One per session; the catalogue's Send goes through it.
 */
fun interface SpiralRefusalSends {
    /** The raw send into [room], asking [sheet]; «Not now» fails it with a [SpiralSendNotNowException], nothing sent. */
    fun rawSend(room: BaseRoom, sheet: SpiralSendRefusalSheet): SpiralPostRawSend
}

/** «Not now» on the resolve sheet: nothing was sent, and nothing more is said. */
class SpiralSendNotNowException : Exception("Not now on the resolve sheet")

enum class SpiralRefusalAnswer {
    /** Trust the devices or withdraw the verification, then send again. */
    SendAnyway,

    /** Send again as it is (the other side may have sorted it out). */
    TryAgain,

    NotNow,

    /**
     * The sheet couldn't be shown at all: no screen of the room put it up in time, or it can't name the user. The person decided nothing, so
     * for a raw send this is a failure they are told about, never a quiet «not now» (agreed with iOS 2026-12-10, its `notShown`).
     */
    NotShown,
}

/**
 * The threads this device opened over a room, for the room underneath (I6 § 2.6 step 8): after a send from such a thread, the thread
 * closes and the room says where it went. One per session.
 */
interface SpiralOpenedThreads {
    /**
     * [threadRoot] was opened over the room [overRoomId]. [publishRoomId] is where its drafts go when it was opened from the catalogue
     * over that room (iOS `SpiralPublishRoom`), whatever room a draft names; none in I6, where the draft's own and the posts crate decide.
     */
    fun opened(threadRoot: EventId, overRoomId: RoomId, publishRoomId: RoomId? = null)

    /** The room [threadRoot] was opened over, if this device opened it so. */
    fun overRoom(threadRoot: EventId): RoomId?

    /** The room [threadRoot]'s drafts go to, if it was opened from the catalogue on this device (I7 § 6). */
    fun publishRoom(threadRoot: EventId): RoomId?

    /** A thread to close now that its post went. */
    val closeRequests: Flow<EventId>

    fun close(threadRoot: EventId)

    /** [threadRoot]'s screen is gone: it is forgotten, and opened again by hand it is the DM's. */
    fun closed(threadRoot: EventId)

    /**
     * [postId] was published into [roomId] from a thread opened over it: once that room is in front again, it goes to the post, as to a
     * message sent there (I6 § 2.6.8).
     */
    fun published(roomId: RoomId, postId: EventId)

    /** The post each room is to go to ([published]), until it has ([jumped]). */
    val publishedPosts: StateFlow<Map<RoomId, EventId>>

    /** [roomId] went to [postId]. */
    fun jumped(roomId: RoomId, postId: EventId)
}
