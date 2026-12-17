/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.registry.CallStart
import io.element.android.features.spiralcall.impl.registry.IncomingRing
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

const val PRESENTER_CALL = "call-1"

/** The registry as the screens see it: its calls, and what they asked of it. */
class FakeCallRegistry : CallRegistry {
    override val slots = MutableStateFlow(Slots())
    override val calls = MutableStateFlow<Map<String, CallSnapshot>>(emptyMap())
    override val ended = MutableStateFlow<Map<String, CallSnapshot>>(emptyMap())
    override val waitingRing = MutableStateFlow<WaitingRing?>(null)
    val hungUp = mutableListOf<String>()

    /** Whether the call screen said it is in front, last. */
    var isCallScreenShown: Boolean? = null
    var swaps = 0
    val answered = mutableListOf<String>()
    val declined = mutableListOf<String>()

    /** What an answer comes to. */
    var answerResult: (String) -> CallStart = { CallStart.Gone }
    val started = mutableListOf<String>()
    val startedRooms = mutableListOf<RoomId>()

    /** What each start answers, by its id; it waits until completed. A start that joined another has none of its own. */
    val startResults = mutableMapOf<String, CompletableDeferred<CallStart>>()

    /** The start under way in each room, as the registry joins them. */
    private val startsUnderWay = mutableMapOf<RoomId, CompletableDeferred<CallStart>>()

    /** What each start came to, by every id it was asked under; a test clears it to say the process never saw them. */
    val outcomes = mutableMapOf<String, CompletableDeferred<CallStart>>()
    val abandoned = mutableListOf<String>()

    fun put(state: CallSessionState, encrypted: Boolean = false, scope: CallScope = CallScope.DIRECT, id: String = PRESENTER_CALL) {
        calls.value = mapOf(
            id to CallSnapshot(id, SessionId("@me:spiral.test"), RoomId("!dm:spiral.test"), "Mira", null, CallMedia.AUDIO, scope, encrypted, state)
        )
    }

    /** The call ended and was let go between two of its screen's frames: only [ended] says how. */
    fun endAndLetGo(state: CallSessionState, id: String = PRESENTER_CALL) {
        val snapshot = calls.value.getValue(id).copy(state = state)
        ended.value += id to snapshot
        calls.value -= id
    }

    /** One more call, beside those there: [title] in its own room. */
    fun add(id: String, title: String, state: CallSessionState) {
        val snapshot = CallSnapshot(id, SessionId("@me:spiral.test"), RoomId("!$id:spiral.test"), title, null, CallMedia.AUDIO, CallScope.DIRECT, false, state)
        calls.value += id to snapshot
    }

    override fun ring(ring: IncomingRing) = Unit

    override suspend fun answer(id: String): CallStart {
        answered += id
        return answerResult(id)
    }

    override suspend fun decline(id: String, ring: IncomingRing?): Boolean {
        declined += id
        return true
    }

    override fun callScreenShown(isShown: Boolean) {
        isCallScreenShown = isShown
    }

    override val isCallScreenInWindow = MutableStateFlow(false)

    override fun callScreenInWindow(isInWindow: Boolean) {
        isCallScreenInWindow.value = isInWindow
    }

    /** Whether the calls can be seen, each time a screen's start or stop says it, counted as the registry counts. */
    val seen = mutableListOf<Boolean>()
    private var startedScreens = 0

    override fun callScreenStarted() {
        startedScreens++
        seen += true
    }

    override fun callScreenStopped(isRecreating: Boolean) {
        startedScreens = (startedScreens - 1).coerceAtLeast(0)
        if (startedScreens == 0 && !isRecreating) seen += false
    }

    override fun swap() {
        swaps++
    }

    override suspend fun dismissed(id: String, ring: IncomingRing?, deadlineElapsedMs: Long) = true

    override suspend fun start(id: String, sessionId: SessionId, roomId: RoomId, media: CallMedia): CallStart {
        started += id
        startedRooms += roomId
        // A second start for a room whose start is under way is that start, as in the registry
        val starting = startsUnderWay[roomId]?.takeUnless { it.isCompleted } ?: startResults.getOrPut(id) { CompletableDeferred() }
        startsUnderWay[roomId] = starting
        outcomes[id] = starting
        return starting.await()
    }

    override suspend fun startOutcome(id: String): CallStart? = outcomes[id]?.await()

    override fun abandonStart(id: String) {
        abandoned += id
    }

    val opened = mutableListOf<String>()

    override fun opened(callId: String) {
        opened += callId
    }

    override fun hangUp(id: String) {
        hungUp += id
    }

    val unknownRingsCleared = mutableListOf<String>()

    override suspend fun clearUnknownRing(id: String) {
        unknownRingsCleared += id
    }

    override suspend fun endAll() = Unit

    override fun session(id: String): CallSession? = null

    /** What the screens asked of the stage hold, in order: «<id>:<held>». */
    val stageHolds = mutableListOf<String>()

    override fun holdStage(id: String, held: Boolean) {
        stageHolds += "$id:$held"
    }

    override fun ringIdOf(eventId: EventId): String? = null
}
