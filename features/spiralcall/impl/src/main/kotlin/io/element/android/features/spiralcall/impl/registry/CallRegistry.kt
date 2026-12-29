/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallVoiceLevels
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantControls
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.CallTranslationControls
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * A ring as its push brought it (upstream's `CallNotificationData`, which this module can't see). [timestamp] and
 * [expirationTimestamp] are the ring event's own times: the ring's length comes from them, never from this phone's clock.
 */
data class IncomingRing(
    val sessionId: SessionId,
    val roomId: RoomId,
    val eventId: EventId,
    val senderId: UserId,
    val roomName: String?,
    val senderName: String?,
    val avatarUrl: String?,
    val notificationChannelId: String,
    val timestamp: Long,
    val expirationTimestamp: Long,
    val textContent: String?,
    val isVideo: Boolean,
)

/** One call of this process as its screen, bar and notification show it. */
data class CallSnapshot(
    val id: String,
    val sessionId: SessionId,
    val roomId: RoomId,
    /** The person for a DM, the room for a group (iOS `ringDisplayName`). */
    val title: String,
    val avatarUrl: String?,
    val media: CallMedia,
    val scope: CallScope,
    val isRoomEncrypted: Boolean,
    val state: CallSessionState,
)

/** A ring showing while a call is on here (W7 § 8.4): the call screen shows it as a banner. */
data class WaitingRing(
    val id: String,
    /** The person for a DM, «Room — Person» for a group, as the ring's notification says. */
    val title: String,
    val avatarUrl: String?,
    val isVideo: Boolean,
)

/** What came of [CallRegistry.start] or [CallRegistry.answer]. */
sealed interface CallStart {
    data class Started(val id: String) : CallStart

    /** Android refused the foreground service: nothing joined, a ring goes on until its time (K1–K3 § 6.5). */
    data object ServiceRefused : CallStart

    /** A phone call has the audio: no Spiral call starts meanwhile (K1–K3 § 6.6, Q2). */
    data object PhoneCallActive : CallStart

    /** The room, or the ring, is gone; nothing to show. */
    data object Gone : CallStart
}

/**
 * The process's calls and rings (K1–K3 § 6.3, W7 § 8.3–8.4): the core's slots ([Slots]) with their effects run, one ring
 * per id with its own timer and watchers, and the calls' sessions. One actor: every command is queued on the calls' thread.
 */
interface CallRegistry {
    val slots: StateFlow<Slots>

    /** The calls that have a session, by id, the ended ones too until their teardown is over. */
    val calls: StateFlow<Map<String, CallSnapshot>>

    /**
     * The calls a new one in [roomId] would end at this moment, by id, in this order: the one that is on, the one held behind it, one
     * answered or still opening for its start. None in the room of one of them, which it opens or swaps in ([start]), and none under a
     * phone call, where it is refused. From any thread.
     */
    fun endedByStart(sessionId: SessionId, roomId: RoomId): List<String>

    /** [endedByStart] now, and each time it is another: a call ended, came or was swapped. */
    fun followEndedByStart(sessionId: SessionId, roomId: RoomId): Flow<List<String>>

    /**
     * The last calls whose teardown is over, by id, each as it ended: a call whose end and teardown both fall between two frames
     * of its screen (a start that fails with nothing to leave) is gone from [calls] before the screen saw its end, and still says it.
     */
    val ended: StateFlow<Map<String, CallSnapshot>>

    /** The ring that shows while a call is on here, for the call screen's banner; null when none does. */
    val waitingRing: StateFlow<WaitingRing?>

    /**
     * Whether the call screen is in front (resumed). While it is, a waiting ring is its banner and posts no notification; when it
     * goes, the ring's quiet notification is posted for the time the ring has left (K1–K3 § 6.4).
     */
    fun callScreenShown(isShown: Boolean)

    /**
     * Whether the call screen shows as the floating window (Android's picture-in-picture). The window is the way back to the
     * call while it shows, so the call bar steps aside instead of showing under it.
     */
    val isCallScreenInWindow: StateFlow<Boolean>

    /** The call screen went into the floating window, or left it (back to full screen, closed, or stopped). */
    fun callScreenInWindow(isInWindow: Boolean)

    /**
     * A call screen started: the person can see the calls, full or in the floating window (not [callScreenShown]'s "in front",
     * which a window or an alert over the screen ends). The cameras send again as the person left them
     * (`call-pip-and-camera-both-apps.md`).
     */
    fun callScreenStarted()

    /**
     * A call screen stopped. When none is left started, nobody can see the calls and every camera pauses; a stop for a
     * recreation ([isRecreating]) is the same screen coming back at once, not a pause. Counted, so a closing screen's late stop
     * never pauses the one already showing.
     */
    fun callScreenStopped(isRecreating: Boolean)

    /**
     * Active and held change places (W7 § 8.4): the active call is held, its microphone off, before the other resumes. Nothing
     * without both, or with either one ending.
     */
    fun swap()

    /** A push rang. The same ring event again is nothing (W7 § 8.3). */
    fun ring(ring: IncomingRing)

    /**
     * The person answered ring [id], from a visible activity (K1–K3 § 6.5): the foreground service starts first, and only
     * then is the ring answered and its call joined. It runs on in the registry if the screen goes away meanwhile; whatever
     * ends it early gives back what it took. A ring the registry doesn't know (its process died) takes its notification down.
     */
    suspend fun answer(id: String): CallStart

    /**
     * The person declined ring [id] here. [ring] is what its intent carried: after the process died the registry knows no
     * ring, and the decline is sent from it (§ 6.3 row 5). Returns once the decline went out, or failed within its bound.
     *
     * @return false when the decline couldn't be sent in time: the caller hands it on to a job.
     */
    suspend fun decline(id: String, ring: IncomingRing?): Boolean

    /**
     * The ring's notification was swiped away. Before [deadlineElapsedMs] (its end, on `elapsedRealtime`) it is a decline;
     * at or after it, the ring timed out (§ 6.3 row 9).
     */
    suspend fun dismissed(id: String, ring: IncomingRing?, deadlineElapsedMs: Long): Boolean

    /**
     * An outgoing call [id] (the screen mints it, so it finds the call again after a recreation), from a visible activity: the
     * foreground service first, then the session (§ 6.5). It runs on in the registry if the screen goes away meanwhile. A
     * second start for a room whose start is under way joins it; a start in the room of a call that is on here is that call, a
     * held one swapped in (W7 § 8.4). A
     * start superseded while its room opens (a later Call, an answer) comes to [CallStart.Gone] and never registers.
     */
    suspend fun start(id: String, sessionId: SessionId, roomId: RoomId, media: CallMedia): CallStart

    /**
     * What the start asked for under [id] came to, or comes to, for a screen recreated while it ran: it may have joined an
     * earlier start, whose call has that start's id. Null when this process never saw it.
     */
    suspend fun startOutcome(id: String): CallStart?

    /**
     * The screen that asked for start [id] left it (another Call, or a call that is on took the screen): if it is still
     * opening it registers nothing, unless its room is called again. Returns at once; the registry does it on its thread.
     */
    fun abandonStart(id: String)

    /** The person opened the screen of call [callId], which is on: their latest ask, so no start or answer opening replaces it. */
    fun opened(callId: String)

    fun hangUp(id: String)

    /** Sign-out: every ring and call ends, and this returns once their sessions have stopped (§ 6.3). */
    suspend fun endAll()

    /** The ring screen of ring [id] opened, and the registry knows no such ring (its process died): its notification ends. */
    suspend fun clearUnknownRing(id: String)

    /** The live session of call [id], for its screen's controls; null once it has ended. Only on the calls' thread's terms. */
    fun session(id: String): CallSession?

    /** A screen reader reads call [id]'s screen: its group stage holds still on its person while [held] (W7 § 4.9). */
    fun holdStage(id: String, held: Boolean) {
        session(id)?.holdStage(held)
    }

    /** What call [id]'s screen does with its translation; null once the call has ended. */
    fun translationOf(id: String): CallTranslationControls? = session(id)

    /** What call [id]'s screen asks of its assistants; null once the call has ended, and in a call that shows none. */
    fun assistantsOf(id: String): CallAssistantControls? = session(id)?.assistantControls

    /**
     * The voices of call [id] for its drawings, from any thread; silence while it has no session, before one and after it. One object for
     * a drawing's whole life: the session is looked up at each read.
     */
    fun voiceLevelsOf(id: String): CallVoiceLevels = object : CallVoiceLevels {
        override fun levelOf(userId: String): Double = session(id)?.voiceLevels?.levelOf(userId) ?: 0.0

        override val loudest: Double get() = session(id)?.voiceLevels?.loudest ?: 0.0
    }

    /** The ring of [eventId] showing now, or kept, if any. */
    fun ringIdOf(eventId: EventId): String?
}
