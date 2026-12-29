/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.features.roomtools.api.ToolAnswer
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.features.roomtools.test.FakeRoomToolsWriter
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeToolsApi
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.CallTranslationArm
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.agents.api.tools.CallTranslationGesture
import io.element.android.libraries.agents.api.tools.CallTranslationStep
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.agents.test.FakeCallTranslationWrite
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

/** The steps of Rust's store, done: what each asks of the platform and of the phone, and what it is answered. */
@OptIn(ExperimentalCoroutinesApi::class)
class CallTranslationStoreTest {
    private val languages = FakeListeningLanguages()
    private val writer = FakeRoomToolsWriter()
    private var isRoomRead = true
    private var write = FakeCallTranslationWrite(emptyList())
    private val gestures = mutableListOf<CallTranslationGesture>()
    private val notNows = FakeAiNotNows()
    private var reason: (CallTranslationStep.End, CallTranslationBlock?, CallTranslationGesture, CallTranslationTool?) -> CallTranslationBlock? =
        { _, _, _, _ -> null }
    private var aiConsent: AiConsent? = UNDECIDED
    private var serverConsent: AiConsentRead = AiConsentRead.Known(UNDECIDED)

    @Test
    fun `it reads the room and the phone, arms as the tool's form says, and then keeps the language`() = runTest {
        languages.kept = "en"
        write = FakeCallTranslationWrite(
            listOf(CallTranslationStep.ReadRoom, CallTranslationStep.Arm(AGENT, "uk", replacesToolId = "t1", asksForAi = false), keeps("uk"))
        )
        assertThat(store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch).end).isEqualTo(keeps(languages.kept))
        assertThat(write.answers).containsExactly(ROOM to "en", CallTranslationArm.Armed).inOrder()
        assertThat(writer.arms).containsExactly(
            FakeRoomToolsWriter.Arm(AGENT, A_ROOM_ID, ToolParams.LiveTranslate("uk"), ToolTrigger.OnVoiceCall(AudienceScope.Anyone), "t1")
        )
        assertThat(languages.kept).isEqualTo("uk")
        assertThat(write.isClosed).isTrue()
    }

    @Test
    fun `turning off hands Rust the answer as it came, and forgets the language when Rust says so`() = runTest {
        languages.kept = "uk"
        writer.turnOffAnswer = ToolAnswer(202, """{"status":"awaiting_consent"}""")
        write = FakeCallTranslationWrite(listOf(CallTranslationStep.Disable(AGENT, "t1"), keeps(null)))
        assertThat(store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch).end).isEqualTo(keeps(languages.kept))
        assertThat(writer.turnOffs).containsExactly("t1")
        assertThat(write.answers).containsExactly(202 to """{"status":"awaiting_consent"}""")
        assertThat(languages.kept).isNull()
    }

    @Test
    fun `a room, or a phone, that couldn't be read is told to Rust as no answer, and nothing is kept`() = runTest {
        isRoomRead = false
        write = FakeCallTranslationWrite(listOf(CallTranslationStep.ReadRoom, FAILED))
        assertThat(store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch).end).isEqualTo(FAILED)
        assertThat(write.answers).containsExactly(null to null)
        assertThat(store().read(A_ROOM_ID, AGENT)).isNull()

        isRoomRead = true
        languages.isBroken = true
        write = FakeCallTranslationWrite(listOf(CallTranslationStep.ReadRoom, FAILED))
        store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch)
        assertThat(write.answers).containsExactly(null to null)
        assertThat(store().read(A_ROOM_ID, AGENT)).isNull()
        assertThat(writer.arms).isEmpty()
    }

    @Test
    fun `each refusal goes to Rust as it came, and what Rust makes of them is the answer`() = runTest {
        writer.armResults += listOf(ToolWriteResult.Refused(ToolWriteError.ReplacedGone), ToolWriteResult.Refused(ToolWriteError.CapReached))
        val refused = CallTranslationStep.Refused(CallTranslationBlock.CapReached, remembersNotNow = false)
        write = FakeCallTranslationWrite(listOf(ARM, ARM, refused))
        assertThat(store().store(A_ROOM_ID, WANTED, CallTranslationChange.Language).end).isEqualTo(refused)
        assertThat(write.answers).containsExactly(
            CallTranslationArm.Failed(ToolWriteError.ReplacedGone),
            CallTranslationArm.Failed(ToolWriteError.CapReached),
        ).inOrder()
        assertThat(languages.kept).isNull()

        // Listening only: kept, with the reason
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.CapReached)
        write = FakeCallTranslationWrite(listOf(ARM, keeps("uk", blocked = CallTranslationBlock.CapReached)))
        assertThat(store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch).end).isEqualTo(keeps("uk", blocked = CallTranslationBlock.CapReached))
        assertThat(languages.kept).isEqualTo("uk")
    }

    @Test
    fun `without AI allowed it stops to ask only if Rust says so, and never twice`() = runTest {
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
        write = FakeCallTranslationWrite(listOf(ARM, FAILED))
        assertThat(store().store(A_ROOM_ID, WANTED, CallTranslationChange.AssistantRow)).isEqualTo(CallTranslationStored.NeedsAiConsent)
        assertThat(write.answers).isEmpty()
        assertThat(write.isClosed).isTrue()
        assertThat(languages.kept).isNull()

        // After a yes, and where nobody is to be asked, the refusal goes back as it came
        val asItCame = CallTranslationArm.Failed(ToolWriteError.AiConsentRequired)
        write = FakeCallTranslationWrite(listOf(ARM, FAILED))
        assertThat(store().store(A_ROOM_ID, WANTED, CallTranslationChange.AssistantRow, isAiAllowed = true).end).isEqualTo(FAILED)
        assertThat(write.answers).containsExactly(asItCame)
        write = FakeCallTranslationWrite(listOf(ARM.copy(asksForAi = false), keeps("uk", blocked = CallTranslationBlock.AiNotAllowed)))
        assertThat(store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch).end).isEqualTo(keeps("uk", blocked = CallTranslationBlock.AiNotAllowed))
        assertThat(write.answers).containsExactly(asItCame)
    }

    @Test
    fun `with the page gone nobody can be asked, and Rust is told so`() = runTest {
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
        write = FakeCallTranslationWrite(listOf(ARM, keeps("uk", blocked = CallTranslationBlock.AiNotAllowed)))
        val stored = store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch, canAsk = { false })
        assertThat(stored.end).isEqualTo(keeps("uk", blocked = CallTranslationBlock.AiNotAllowed))
        assertThat(write.answers).containsExactly(CallTranslationArm.NotAsked)
        assertThat(languages.kept).isEqualTo("uk")
    }

    @Test
    fun `Rust is told what the person did, and after the question the same with their answer`() = runTest {
        suspend fun gesture(change: CallTranslationChange, isAiAllowed: Boolean? = null): CallTranslationGesture {
            write = FakeCallTranslationWrite(emptyList())
            store().store(A_ROOM_ID, WANTED, change, isAiAllowed)
            return gestures.last()
        }
        assertThat(gesture(CallTranslationChange.Switch)).isEqualTo(CallTranslationGesture.TurnedOn(neverAnswered = true))
        assertThat(gesture(CallTranslationChange.AssistantRow)).isEqualTo(CallTranslationGesture.AssistantRow)
        assertThat(gesture(CallTranslationChange.Language)).isEqualTo(CallTranslationGesture.Language(neverAnswered = true))
        // Allowed by now, and still the first one's gesture: a second refusal is a failure, not «AI isn't allowed»
        aiConsent = UNDECIDED.copy(granted = true, decidedVersion = "2")
        assertThat(gesture(CallTranslationChange.Switch, isAiAllowed = true)).isEqualTo(CallTranslationGesture.TurnedOn(neverAnswered = true))
        assertThat(gesture(CallTranslationChange.Language, isAiAllowed = true)).isEqualTo(CallTranslationGesture.Language(neverAnswered = true))
        assertThat(gesture(CallTranslationChange.Switch, isAiAllowed = false)).isEqualTo(CallTranslationGesture.AfterNotNow(wasRow = false))
        assertThat(gesture(CallTranslationChange.AssistantRow, isAiAllowed = false)).isEqualTo(CallTranslationGesture.AfterNotNow(wasRow = true))
    }

    @Test
    fun `never answered is no decision on the text in force and no Not now remembered, and only when both are known`() = runTest {
        suspend fun neverAnswered(): Boolean {
            write = FakeCallTranslationWrite(emptyList())
            store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch)
            return (gestures.last() as CallTranslationGesture.TurnedOn).neverAnswered
        }
        assertThat(neverAnswered()).isTrue()
        aiConsent = null
        assertThat(neverAnswered()).isTrue()
        serverConsent = AiConsentRead.Failed
        assertThat(neverAnswered()).isFalse()
        // Held as undecided, and answered on another device since
        aiConsent = UNDECIDED
        serverConsent = AiConsentRead.Known(UNDECIDED.copy(decidedVersion = "2"))
        assertThat(neverAnswered()).isFalse()
        serverConsent = AiConsentRead.Known(UNDECIDED)
        notNows.version = "2"
        assertThat(neverAnswered()).isFalse()
        // Said to the text before this one
        notNows.version = "1"
        assertThat(neverAnswered()).isTrue()
        notNows.isBroken = true
        assertThat(neverAnswered()).isFalse()
    }

    @Test
    fun `a Not now is remembered whatever came of the store, with the text it was said to, and only when Rust says so`() = runTest {
        val ends = listOf(
            keeps("uk", blocked = CallTranslationBlock.AiNotAllowed).copy(remembersNotNow = true),
            CallTranslationStep.Refused(CallTranslationBlock.AiNotAllowed, remembersNotNow = true),
            CallTranslationStep.Failed(remembersNotNow = true),
        )
        for (end in ends) {
            notNows.version = null
            write = FakeCallTranslationWrite(listOf(end))
            store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch, isAiAllowed = false)
            assertThat(notNows.version).isEqualTo("2")
        }
        notNows.version = null
        write = FakeCallTranslationWrite(listOf(keeps("uk", blocked = CallTranslationBlock.AiNotAllowed)))
        store().store(A_ROOM_ID, WANTED, CallTranslationChange.AssistantRow, isAiAllowed = false)
        assertThat(notNows.version).isNull()
    }

    @Test
    fun `which reason stands after a store is asked of Rust with what the store was for`() = runTest {
        val asked = mutableListOf<List<Any?>>()
        reason = { step, shown, gesture, chat ->
            asked += listOf(step, shown, gesture, chat)
            CallTranslationBlock.NotHere
        }
        val end = keeps("uk", blocked = CallTranslationBlock.CapReached)
        write = FakeCallTranslationWrite(listOf(end))
        val ended = store().store(A_ROOM_ID, WANTED, CallTranslationChange.AssistantRow) as CallTranslationStored.Ended
        assertThat(store().reason(ended, CallTranslationBlock.AiNotAllowed, WANTED)).isEqualTo(CallTranslationBlock.NotHere)
        assertThat(asked.single()).containsExactly(end, CallTranslationBlock.AiNotAllowed, CallTranslationGesture.AssistantRow, WANTED).inOrder()
    }

    @Test
    fun `a language that couldn't be kept is a failed store`() = runTest {
        languages.isKeepBroken = true
        write = FakeCallTranslationWrite(listOf(keeps("uk")))
        assertThat(store().store(A_ROOM_ID, WANTED, CallTranslationChange.Switch).end).isEqualTo(FAILED)
    }

    @Test
    fun `a read waits for a store that is out, so a page opened over it shows what it came to`() = runTest {
        val arm = CompletableDeferred<Unit>()
        writer.armWait = { arm.await() }
        write = FakeCallTranslationWrite(listOf(ARM, keeps("uk")))
        val store = store()
        val stored = async { store.store(A_ROOM_ID, WANTED, CallTranslationChange.Switch) }
        runCurrent()
        val read = async { store.read(A_ROOM_ID, AGENT) }
        advanceUntilIdle()
        assertThat(read.isCompleted).isFalse()
        arm.complete(Unit)
        assertThat(stored.await().end).isEqualTo(keeps("uk"))
        assertThat(read.await()?.tool?.language).isEqualTo("uk")
        assertThat(read.await()?.agentName).isEqualTo("Nova")
    }

    private fun TestScope.store(): CallTranslationStore {
        val matrixClient = FakeMatrixClient()
        val rules = FakeRoomToolsRules(parseRoomToolsResult = { ROOM.takeIf { _ -> it == "the room" } }, callTranslationWriteResult = { _, gesture ->
            gestures += gesture
            write
        }, callTranslationReasonResult = { step, shown, gesture, chat -> reason(step, shown, gesture, chat) })
        val offline = AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", false))
        val tools = FakeToolsApi(getRoomToolsResult = { if (isRoomRead) AgentPlatformResult.Success("the room".toResponseBody()) else offline })
        val readers = CallTranslationReaders({ FakeAgentPlatformClient(tools = tools) }, rules, languages, testCoroutineDispatchers())
        val consent = FakeAiConsentService(initialValue = aiConsent, refreshResult = { serverConsent })
        return CallTranslationStore(matrixClient, readers, languages, writer, rules, consent, notNows)
    }

    private companion object {
        val AGENT = AgentId.of("mine")
        val ARM = CallTranslationStep.Arm(AGENT, "uk", replacesToolId = null, asksForAi = true)

        /** How Rust ended it. */
        val CallTranslationStored.end get() = (this as CallTranslationStored.Ended).step
        val FAILED = CallTranslationStep.Failed(remembersNotNow = false)
        val UNDECIDED = AiConsent(granted = false, currentVersion = "2", decidedVersion = "1")
        val ROOM = RoomToolsRead(
            A_ROOM_ID,
            persistentListOf(RoomToolsAgent(AGENT, "@assistant-me:spiral.test", "Nova", null, isMine = true, tools = persistentListOf())),
        )
        val WANTED = CallTranslationTool(
            isEnabled = true,
            language = "uk",
            translatesIfNobodyDoes = true,
            toolId = null,
            agentId = AGENT,
            isEditable = true,
        )
    }
}

private fun keeps(listenLanguage: String?, blocked: CallTranslationBlock? = null) =
    CallTranslationStep.Store(listenLanguage, blocked, remembersNotNow = false)

/** One account's. */
class FakeAiNotNows(var version: String? = null) : AiNotNows {
    var isBroken = false

    override suspend fun read(sessionId: SessionId): Result<String?> = if (isBroken) Result.failure(IllegalStateException()) else Result.success(version)

    override suspend fun keep(sessionId: SessionId, version: String) {
        this.version = version
    }
}

/** One chat's language, whatever is asked. */
class FakeListeningLanguages(var kept: String? = null) : ListeningLanguages {
    var isBroken = false
    var isKeepBroken = false

    override fun follow(sessionId: SessionId, roomId: RoomId): Flow<String?> = flowOf(kept)

    override suspend fun read(sessionId: SessionId, roomId: RoomId): Result<String?> {
        check(sessionId == A_SESSION_ID && roomId == A_ROOM_ID)
        return if (isBroken) Result.failure(IllegalStateException()) else Result.success(kept)
    }

    override suspend fun keep(sessionId: SessionId, roomId: RoomId, language: String?): Result<Unit> {
        if (isKeepBroken) return Result.failure(IllegalStateException())
        kept = language
        return Result.success(Unit)
    }
}
