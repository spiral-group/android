/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallVoiceLevels
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantControls
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.registry.CallStart
import io.element.android.features.spiralcall.impl.registry.IncomingRing
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.CallTranslationControls
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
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

    /** The calls a start ends now, whatever its room. */
    val endedByStart = MutableStateFlow<List<String>>(emptyList())

    override fun endedByStart(sessionId: SessionId, roomId: RoomId) = endedByStart.value

    override fun followEndedByStart(sessionId: SessionId, roomId: RoomId) = endedByStart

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

    /** The call's session, for a test of what reaches it; null when it asks for none. */
    var session: CallSession? = null

    override fun session(id: String): CallSession? = session

    /** Whose voices were read for a drawing: the call's id, and the person's, or null for the loudest. */
    val voicesRead = mutableSetOf<Pair<String, String?>>()

    /** The calls whose voices a screen or a bar took. */
    val voicesGiven = mutableListOf<String>()

    override fun voiceLevelsOf(id: String): CallVoiceLevels {
        voicesGiven += id
        return object : CallVoiceLevels {
            override fun levelOf(userId: String): Double {
                voicesRead += id to userId
                return 0.0
            }

            override val loudest: Double
                get() {
                    voicesRead += id to null
                    return 0.0
                }
        }
    }

    /** What the screens asked of the calls' translations, in order. */
    val translations = mutableListOf<String>()

    /** What the assistants of any call were asked, in order. */
    val assistants = FakeCallAssistantControls()

    override fun assistantsOf(id: String): CallAssistantControls = assistants

    override fun translationOf(id: String) = object : CallTranslationControls {
        override fun listenTo(language: String?) = tell("listen $language")

        override fun markLanguagesSeen() = tell("seen")

        override fun setCapsuleSeen(seen: Boolean) = tell("capsule ${if (seen) "seen" else "unseen"}")

        override fun capsuleDone(id: Long) = tell("done $id")

        private fun tell(what: String) {
            translations += "$id: $what"
        }
    }

    /** What the screens asked of the stage hold, in order: «<id>:<held>». */
    val stageHolds = mutableListOf<String>()

    override fun holdStage(id: String, held: Boolean) {
        stageHolds += "$id:$held"
    }

    override fun ringIdOf(eventId: EventId): String? = null
}

/** Keeps what was asked, in order; [writes] without the sheet's coming and going. */
class FakeCallAssistantControls : CallAssistantControls {
    val asked = mutableListOf<String>()
    val writes: List<String> get() = asked.filterNot { it == "opened" || it == "closed" || it == "readAgain" || it.startsWith("taken") }

    override fun sheetOpened() = add("opened")
    override fun sheetClosed() = add("closed")
    override fun readAgain() = add("readAgain")
    override fun cameBack() = add("cameBack")

    /** Whose job each [set] was for. */
    val setFor = mutableListOf<String?>()

    override fun set(job: AssistantJob, isOn: Boolean, agentUserId: String?) {
        setFor += agentUserId
        add("$job $isOn")
    }
    override fun startTranslation() = add("translate")
    override fun stopTranslation() = add("translate off")
    override fun undoChatTool() = add("undo the chat's tool")
    override fun translateInto(language: String) = add("into $language")
    override fun continueTranslation(language: String) = add("continue $language")
    override fun tryAgain(job: AssistantJob) = add("tryAgain $job")
    override fun pick(agentId: String, job: AssistantJob) = add("pick $agentId $job")
    override fun pickNeighbour(language: String) = add("neighbour $language")
    override fun remove(sessionId: String) = add("remove $sessionId")
    override fun resume(agentId: String) = add("resume $agentId")
    override fun removeFromChat(agentUserId: String) = add("removeFromChat $agentUserId")
    override fun requestTaken(id: Long) = add("taken $id")

    private fun add(what: String) {
        asked += what
    }
}
