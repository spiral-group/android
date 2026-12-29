/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.call.impl.spiral

import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.registry.CallStart
import io.element.android.features.spiralcall.impl.registry.IncomingRing
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.flow.MutableStateFlow

/** What upstream's ring code asked of the registry. */
class FakeCallRegistry : CallRegistry {
    override val slots = MutableStateFlow(Slots())
    override val calls = MutableStateFlow<Map<String, CallSnapshot>>(emptyMap())
    override val ended = MutableStateFlow<Map<String, CallSnapshot>>(emptyMap())
    override val waitingRing = MutableStateFlow<WaitingRing?>(null)
    val rung = mutableListOf<IncomingRing>()
    val declined = mutableListOf<Pair<String, IncomingRing?>>()
    val dismissed = mutableListOf<Triple<String, IncomingRing?, Long>>()
    val hungUp = mutableListOf<String>()

    /** The calls a start ends now, whatever its room. */
    val endedByStart = MutableStateFlow<List<String>>(emptyList())

    override fun endedByStart(sessionId: SessionId, roomId: RoomId) = endedByStart.value

    override fun followEndedByStart(sessionId: SessionId, roomId: RoomId) = endedByStart

    override fun ring(ring: IncomingRing) {
        rung += ring
    }

    val answered = mutableListOf<String>()

    /** What an answer says; it waits until completed. */
    var answerResult = kotlinx.coroutines.CompletableDeferred<CallStart>()

    override suspend fun answer(id: String): CallStart {
        answered += id
        return answerResult.await()
    }

    override suspend fun decline(id: String, ring: IncomingRing?): Boolean {
        declined += id to ring
        return true
    }

    override suspend fun dismissed(id: String, ring: IncomingRing?, deadlineElapsedMs: Long): Boolean {
        dismissed += Triple(id, ring, deadlineElapsedMs)
        return true
    }

    override suspend fun start(id: String, sessionId: SessionId, roomId: RoomId, media: CallMedia) = CallStart.Gone

    override suspend fun startOutcome(id: String): CallStart? = null

    override fun abandonStart(id: String) = Unit

    override fun opened(callId: String) = Unit

    override fun callScreenShown(isShown: Boolean) = Unit

    override val isCallScreenInWindow = MutableStateFlow(false)

    override fun callScreenInWindow(isInWindow: Boolean) = Unit

    override fun callScreenStarted() = Unit

    override fun callScreenStopped(isRecreating: Boolean) = Unit

    override fun swap() = Unit

    override fun hangUp(id: String) {
        hungUp += id
    }

    val unknownRingsCleared = mutableListOf<String>()

    override suspend fun clearUnknownRing(id: String) {
        unknownRingsCleared += id
    }

    override suspend fun endAll() = Unit

    override fun session(id: String): CallSession? = null

    override fun ringIdOf(eventId: EventId): String? = slots.value.ringing?.takeIf { it.ringEventId == eventId.value }?.id
}
