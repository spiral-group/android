/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.form

import androidx.compose.runtime.saveable.SaverScope
import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.features.roomtools.impl.AN_AGENT
import io.element.android.features.roomtools.impl.OnScreen
import io.element.android.features.roomtools.impl.aCatalog
import io.element.android.features.roomtools.impl.aRead
import io.element.android.features.roomtools.impl.agent.AgentToolsRoom
import io.element.android.features.roomtools.impl.anAgent
import io.element.android.features.roomtools.impl.anOwnTool
import io.element.android.features.roomtools.impl.common.ToolsRoom
import io.element.android.features.roomtools.test.FakeRoomToolsWriter
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolFormScope
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomMember
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ToolFormPresenterTest {
    private val store = FakeAgentsStore()
    private val writer = FakeRoomToolsWriter()

    // The chat's own tools list read its members before any form opens over it
    private val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = A_ROOM_ID).apply { givenRoomMembersState(RoomMembersState.Ready(persistentListOf())) })
    private val edits = Channel<FormEdit>(Channel.UNLIMITED)
    private val events = mutableListOf<String>()
    private val navigator = object : ToolFormNavigator {
        override fun openLanguage(agentId: AgentId, kind: RoomToolKind, selected: String?) {
            events += "language $selected"
        }

        override fun openMembers(agentId: AgentId, selected: List<String>) {
            events += "members $selected"
        }

        override fun askAiConsent(kind: RoomToolKind) {
            events += "ai consent ${FakeRoomToolsRules.wireOf(kind)}"
        }

        override fun done() {
            events += "done"
        }
    }
    private val consentOff = AiConsent(granted = false, currentVersion = "2", decidedVersion = "2")
    private val consentOn = AiConsent(granted = true, currentVersion = "2", decidedVersion = "2")
    private var aiConsent = FakeAiConsentService()
    private val onScreen = OnScreen<ToolFormState>()
    private val tools = AgentsResource.RoomTools(A_ROOM_ID)
    private val catalog = AgentsResource.ToolsCatalog(AN_AGENT, A_ROOM_ID)

    /** The SDK's answer on a form, as these tests need it: a translation needs a language, a member scope someone. */
    private val rules = FakeRoomToolsRules(
        formCanSubmitResult = { form, isSubmitting ->
            !isSubmitting && (form.kind != RoomToolKind.Translate || form.language.isNotBlank()) && (form.scope !in MEMBER_SCOPES || form.members.isNotEmpty())
        },
    )

    @Test
    fun `a new translation waits for a language from the catalog, then arms once, typed, without replaces`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenLoaded(catalog, aCatalog("translate"))
        onScreen.test(presenter(RoomToolKind.Translate)) { screen ->
            val empty = screen.awaitLast(this)
            assertThat(empty.canSubmit).isFalse()
            empty.eventSink(ToolFormEvent.OpenLanguage)
            screen.awaitLast(this)
            assertThat(events).containsExactly("language null")
            edits.send(FormEdit.Language("pt-BR"))
            val ready = screen.awaitLast(this)
            assertThat(ready.canSubmit).isTrue()
            ready.eventSink(ToolFormEvent.Submit)
            screen.awaitLast(this)
            assertThat(writer.arms.single()).isEqualTo(
                FakeRoomToolsWriter.Arm(AN_AGENT, A_ROOM_ID, ToolParams.Translate("pt-BR"), ToolTrigger.OnMessage(AudienceScope.Anyone), replacesToolId = null)
            )
            assertThat(events.last()).isEqualTo("done")
        }
    }

    @Test
    fun `an edit seeds the form from the tool and is one arm that names it`() = runTest {
        val scope = AudienceScope.EveryoneExcept(listOf("@bob:matrix.org"))
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(anOwnTool("t1", ToolParams.Rephrase("Make it polite"), ToolTrigger.OnMessage(scope))))))
        onScreen.test(presenter(RoomToolKind.Rephrase, toolId = "t1")) { screen ->
            val state = screen.awaitLast(this)
            assertThat(
                state.form
            ).isEqualTo(aToolForm(RoomToolKind.Rephrase, instruction = "Make it polite", scope = ToolFormScope.EveryoneExcept, members = scope.members))
            state.eventSink(ToolFormEvent.SetInstruction("Make it formal"))
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            screen.awaitLast(this)
            assertThat(writer.arms.single().replacesToolId).isEqualTo("t1")
            assertThat(writer.arms.single().params).isEqualTo(ToolParams.Rephrase("Make it formal"))
            assertThat(writer.arms.single().trigger).isEqualTo(ToolTrigger.OnMessage(scope))
        }
    }

    @Test
    fun `from the agent's page, a form naming people shows only once the room's members are known, never with an id`() = runTest {
        val bob = UserId("@bob:matrix.org")
        val scope = AudienceScope.SpecificSenders(listOf(bob.value))
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(anOwnTool("t1", ToolParams.Simplify, ToolTrigger.OnMessage(scope))))))
        // The person's copy of the room, looked up after the form opens. Its members read starts as the SDK's fetcher does: pending,
        // with nobody yet
        val chat = FakeBaseRoom(roomId = A_ROOM_ID).apply { givenUpdateMembersResult { givenRoomMembersState(RoomMembersState.Pending(persistentListOf())) } }
        val agentRoom = AgentToolsRoom(FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, chat) }, A_ROOM_ID)
        onScreen.test(presenter(RoomToolKind.Simplify, toolId = "t1", toolsRoom = agentRoom.toolsRoom)) { screen ->
            val beforeLookup = screen.awaitLast(this)
            assertThat(beforeLookup.form).isNull()
            assertThat(beforeLookup.hasLoadFailed).isFalse()
            backgroundScope.launch { agentRoom.run(store) }
            assertThat(screen.awaitLast(this).form).isNull()
            // The members this device held, lazily loaded: Bob isn't among them yet
            chat.givenRoomMembersState(RoomMembersState.Pending(persistentListOf(aRoomMember(A_SESSION_ID))))
            assertThat(screen.awaitLast(this).form).isNull()
            chat.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(A_SESSION_ID), aRoomMember(bob, displayName = "Bob"))))
            assertThat(screen.awaitLast(this).memberNames).containsExactly("Bob")
        }
    }

    @Test
    fun `a form once shown stays while the members are read again without someone it names`() = runTest {
        val scope = AudienceScope.SpecificSenders(listOf("@bob:matrix.org"))
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(anOwnTool("t1", ToolParams.Simplify, ToolTrigger.OnMessage(scope))))))
        onScreen.test(presenter(RoomToolKind.Simplify, toolId = "t1")) { screen ->
            assertThat(screen.awaitLast(this).form).isNotNull()
            // An agent joins and the members are read again; Bob, who left, isn't among those held
            room.givenRoomMembersState(RoomMembersState.Pending(persistentListOf(aRoomMember(A_SESSION_ID))))
            assertThat(screen.awaitLast(this).form).isNotNull()
        }
    }

    @Test
    fun `from the agent's page, in a chat the person isn't in, the form shows once the lookup found nothing, naming people by their ids`() =
        runTest {
            val scope = AudienceScope.SpecificSenders(listOf("@bob:matrix.org"))
            store.givenLoaded(tools, aRead(anAgent(tools = listOf(anOwnTool("t1", ToolParams.Simplify, ToolTrigger.OnMessage(scope))))))
            val agentRoom = AgentToolsRoom(FakeMatrixClient(), A_ROOM_ID)
            onScreen.test(presenter(RoomToolKind.Simplify, toolId = "t1", toolsRoom = agentRoom.toolsRoom)) { screen ->
                assertThat(screen.awaitLast(this).form).isNull()
                backgroundScope.launch { agentRoom.run(store) }
                val drawn = screen.awaitLast(this)
                assertThat(drawn.form).isNotNull()
                assertThat(drawn.memberNames).containsExactly("bob")
            }
        }

    @Test
    fun `a sixth tool goes to the server, the one judge of the cap, whose refusal keeps the input`() = runTest {
        // Rule A6 (DECISIONS 2026-12-06): no check of the app's before an arm, however many tools the read held says are on
        val five = (1..5).map { anOwnTool("t$it", ToolParams.Rephrase("style $it")) }
        store.givenLoaded(tools, aRead(anAgent(tools = five)))
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.CapReached)
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            val state = screen.awaitLast(this)
            assertThat(writer.arms).hasSize(1)
            assertThat(store.reread).isEmpty()
            assertThat(state.alert).isEqualTo(FormAlert.Refused(ToolWriteError.CapReached))
            assertThat(state.form).isEqualTo(aToolForm(RoomToolKind.Simplify))
        }
    }

    @Test
    fun `a duplicate goes to the server too, whatever the read held says`() = runTest {
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(anOwnTool("t1", ToolParams.Simplify)))))
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.Duplicate)
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            val state = screen.awaitLast(this)
            assertThat(writer.arms.single().params).isEqualTo(ToolParams.Simplify)
            assertThat(state.alert).isEqualTo(FormAlert.Refused(ToolWriteError.Duplicate))
        }
    }

    @Test
    fun `a tool changed elsewhere closes the form when its alert is dismissed`() = runTest {
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(anOwnTool("t1", ToolParams.Simplify)))))
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.ReplacedGone)
        onScreen.test(presenter(RoomToolKind.Simplify, toolId = "t1")) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.SetScope(ToolFormScope.OwnerOnly))
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            val state = screen.awaitLast(this)
            assertThat(state.alert).isEqualTo(FormAlert.Refused(ToolWriteError.ReplacedGone))
            assertThat(events).isEmpty()
            state.eventSink(ToolFormEvent.DismissAlert)
            screen.awaitLast(this)
            assertThat(events).containsExactly("done")
        }
    }

    @Test
    fun `turning off always asks, Cancel keeps the tool, Turn off sends one DELETE`() = runTest {
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(anOwnTool("t1", ToolParams.Correct)))))
        onScreen.test(presenter(RoomToolKind.Correct, toolId = "t1")) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.AskTurnOff)
            val asking = screen.awaitLast(this)
            assertThat(asking.isAskingTurnOff).isTrue()
            asking.eventSink(ToolFormEvent.CancelTurnOff)
            screen.awaitLast(this).eventSink(ToolFormEvent.AskTurnOff)
            assertThat(writer.turnOffs).isEmpty()
            screen.awaitLast(this).eventSink(ToolFormEvent.ConfirmTurnOff)
            screen.awaitLast(this)
            assertThat(writer.turnOffs).containsExactly("t1")
            assertThat(events).containsExactly("done")
        }
    }

    @Test
    fun `a catalog that failed answers the language tap with an alert, and is read again`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenRead(catalog, AgentsRead.Failed(AgentsError.Server(500)))
        onScreen.test(presenter(RoomToolKind.Translate)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.OpenLanguage)
            assertThat(screen.awaitLast(this).alert).isEqualTo(FormAlert.CatalogFailed)
            assertThat(store.reread).containsExactly(catalog)
            assertThat(events).isEmpty()
        }
    }

    @Test
    fun `a member scope needs someone, and switching scope keeps who was chosen`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.SetScope(ToolFormScope.SpecificSenders))
            assertThat(screen.awaitLast(this).canSubmit).isFalse()
            edits.send(FormEdit.Members(listOf("@bob:matrix.org")))
            assertThat(screen.awaitLast(this).canSubmit).isTrue()
            screen.awaitLast(this).eventSink(ToolFormEvent.SetScope(ToolFormScope.Anyone))
            screen.awaitLast(this).eventSink(ToolFormEvent.SetScope(ToolFormScope.SpecificSenders))
            assertThat(screen.awaitLast(this).form?.members).containsExactly("@bob:matrix.org")
        }
    }

    @Test
    fun `the people row shows where the SDK says the chosen scope takes people`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        val asked = mutableListOf<ToolFormScope>()
        val sdk = FakeRoomToolsRules(
            formScopeNeedsMembersResult = { scope ->
                asked += scope
                scope == ToolFormScope.OwnerOnly
            },
        )
        val presenter = ToolFormPresenter(
            ToolsRoom.of(room),
            AN_AGENT,
            RoomToolKind.Simplify,
            null,
            navigator,
            edits.receiveAsFlow(),
            store,
            writer,
            aiConsent,
            sdk,
        )
        onScreen.test(presenter) { screen ->
            assertThat(screen.awaitLast(this).showsMembers).isFalse()
            screen.awaitLast(this).eventSink(ToolFormEvent.SetScope(ToolFormScope.OwnerOnly))
            assertThat(screen.awaitLast(this).showsMembers).isTrue()
            screen.awaitLast(this).eventSink(ToolFormEvent.SetScope(ToolFormScope.SpecificSenders))
            assertThat(screen.awaitLast(this).showsMembers).isFalse()
        }
        assertThat(asked).containsAtLeast(ToolFormScope.Anyone, ToolFormScope.OwnerOnly, ToolFormScope.SpecificSenders)
    }

    @Test
    fun `the form survives its saved state`() {
        val form = aToolForm(RoomToolKind.Custom, instruction = "Turn it into a to-do", scope = ToolFormScope.EveryoneExcept, members = listOf("@a:s", "@b:s"))
        val saved = with(ToolFormSaver) { SaverScope { true }.save(form) }!!

        assertThat(ToolFormSaver.restore(saved)).isEqualTo(form)
    }

    @Test
    fun `an edit whose tool can't be read says so with Retry, rather than waiting for ever`() = runTest {
        store.givenRead(tools, AgentsRead.Failed(AgentsError.Server(500)))
        onScreen.test(presenter(RoomToolKind.Simplify, toolId = "t1")) { screen ->
            val state = screen.awaitLast(this)
            assertThat(state.form).isNull()
            assertThat(state.hasLoadFailed).isTrue()
            state.eventSink(ToolFormEvent.Retry)
            screen.awaitLast(this)
            assertThat(store.reread).containsExactly(tools)
        }
    }

    @Test
    fun `with AI consent off the sheet comes before any arm, and Allow arms once`() = runTest {
        aiConsent = FakeAiConsentService(initialValue = consentOff, refreshResult = { AiConsentRead.Known(consentOff) })
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenLoaded(catalog, aCatalog("simplify", aiConsentKinds = setOf(RoomToolKind.Simplify)))
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            val asking = screen.awaitLast(this)
            assertThat(writer.arms).isEmpty()
            assertThat(events).containsExactly("ai consent simplify")
            // The form waits under the sheet: no second tap meanwhile
            assertThat(asking.isWriting).isTrue()
            assertThat(asking.canSubmit).isFalse()
            edits.send(FormEdit.AiConsent(isAllowed = true))
            val armed = screen.awaitLast(this)
            assertThat(writer.arms.single().params).isEqualTo(ToolParams.Simplify)
            assertThat(armed.alert).isNull()
            assertThat(events).containsExactly("ai consent simplify", "done").inOrder()
        }
    }

    @Test
    fun `Not now on the sheet arms nothing and says nothing`() = runTest {
        aiConsent = FakeAiConsentService(initialValue = consentOff, refreshResult = { AiConsentRead.Known(consentOff) })
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenLoaded(catalog, aCatalog("simplify", aiConsentKinds = setOf(RoomToolKind.Simplify)))
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            screen.awaitLast(this)
            edits.send(FormEdit.AiConsent(isAllowed = false))
            val after = screen.awaitLast(this)
            assertThat(writer.arms).isEmpty()
            assertThat(after.alert).isNull()
            assertThat(after.isWriting).isFalse()
            // The input stays, and Turn on works again
            assertThat(after.canSubmit).isTrue()
            assertThat(events).containsExactly("ai consent simplify")
        }
    }

    @Test
    fun `a kind the catalog doesn't mark, or a consent that is on, arms without asking`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenLoaded(catalog, aCatalog("simplify", aiConsentKinds = setOf(RoomToolKind.Translate)))
        aiConsent = FakeAiConsentService(initialValue = consentOff, refreshResult = { AiConsentRead.Known(consentOff) })
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            screen.awaitLast(this)
            assertThat(writer.arms).hasSize(1)
        }
        store.givenLoaded(catalog, aCatalog("simplify", aiConsentKinds = setOf(RoomToolKind.Simplify)))
        aiConsent = FakeAiConsentService(initialValue = consentOn)
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            screen.awaitLast(this)
            assertThat(writer.arms).hasSize(2)
        }
        assertThat(events).containsExactly("done", "done")
    }

    @Test
    fun `a consent allowed on another device meanwhile is read again and not asked for`() = runTest {
        var reads = 0
        aiConsent = FakeAiConsentService(initialValue = consentOff, refreshResult = {
            reads++
            AiConsentRead.Known(consentOn)
        })
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenLoaded(catalog, aCatalog("simplify", aiConsentKinds = setOf(RoomToolKind.Simplify)))
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            screen.awaitLast(this)
            assertThat(reads).isEqualTo(1)
            assertThat(writer.arms).hasSize(1)
            assertThat(events).containsExactly("done")
        }
    }

    @Test
    fun `a fresh read of the consent that fails asks nothing first, and the arm decides`() = runTest {
        aiConsent = FakeAiConsentService(initialValue = consentOff, refreshResult = { AiConsentRead.Failed })
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenLoaded(catalog, aCatalog("simplify", aiConsentKinds = setOf(RoomToolKind.Simplify)))
        writer.armResults += ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            screen.awaitLast(this)
            assertThat(writer.arms).hasSize(1)
            assertThat(events).containsExactly("ai consent simplify")
        }
    }

    @Test
    fun `a consent that could not be read is not off, so the arm goes and its 409 asks`() = runTest {
        // No answer about the consent: null, never «off»
        aiConsent = FakeAiConsentService(initialValue = null)
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenLoaded(catalog, aCatalog("simplify", aiConsentKinds = setOf(RoomToolKind.Simplify)))
        writer.armResults += ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            val asking = screen.awaitLast(this)
            assertThat(writer.arms).hasSize(1)
            assertThat(asking.alert).isNull()
            assertThat(events).containsExactly("ai consent simplify")
            edits.send(FormEdit.AiConsent(isAllowed = true))
            screen.awaitLast(this)
            assertThat(writer.arms).hasSize(2)
            assertThat(events.last()).isEqualTo("done")
        }
    }

    @Test
    fun `a second refusal after Allow is shown, never a second sheet`() = runTest {
        aiConsent = FakeAiConsentService(initialValue = consentOn)
        store.givenLoaded(tools, aRead(anAgent()))
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
        onScreen.test(presenter(RoomToolKind.Correct)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            screen.awaitLast(this)
            edits.send(FormEdit.AiConsent(isAllowed = true))
            val refused = screen.awaitLast(this)
            assertThat(writer.arms).hasSize(2)
            assertThat(refused.alert).isEqualTo(FormAlert.Refused(ToolWriteError.AiConsentRequired))
            assertThat(refused.isWriting).isFalse()
            assertThat(events).containsExactly("ai consent correct")
        }
    }

    @Test
    fun `an edit asks the same way and, allowed, is one arm that names the tool`() = runTest {
        aiConsent = FakeAiConsentService(initialValue = consentOff, refreshResult = { AiConsentRead.Known(consentOff) })
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(anOwnTool("t1", ToolParams.Simplify)))))
        store.givenLoaded(catalog, aCatalog("simplify", aiConsentKinds = setOf(RoomToolKind.Simplify)))
        onScreen.test(presenter(RoomToolKind.Simplify, toolId = "t1")) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.SetScope(ToolFormScope.OwnerOnly))
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            screen.awaitLast(this)
            assertThat(writer.arms).isEmpty()
            edits.send(FormEdit.AiConsent(isAllowed = true))
            screen.awaitLast(this)
            assertThat(writer.arms.single().replacesToolId).isEqualTo("t1")
            assertThat(events).containsExactly("ai consent simplify", "done").inOrder()
        }
    }

    @Test
    fun `a server that couldn't read the consent shows the server's error, not the sheet`() = runTest {
        aiConsent = FakeAiConsentService(initialValue = null)
        store.givenLoaded(tools, aRead(anAgent()))
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.Server)
        onScreen.test(presenter(RoomToolKind.Simplify)) { screen ->
            screen.awaitLast(this).eventSink(ToolFormEvent.Submit)
            val state = screen.awaitLast(this)
            assertThat(state.alert).isEqualTo(FormAlert.Refused(ToolWriteError.Server))
            assertThat(events).isEmpty()
        }
    }

    @Test
    fun `an Allow that comes back after the form lost what waited arms the form as it is`() = runTest {
        // A process death took the arm that waited under the sheet; the sheet's answer still comes back
        aiConsent = FakeAiConsentService(initialValue = consentOn)
        store.givenLoaded(tools, aRead(anAgent()))
        onScreen.test(presenter(RoomToolKind.Summarize)) { screen ->
            screen.awaitLast(this)
            edits.send(FormEdit.AiConsent(isAllowed = true))
            screen.awaitLast(this)
            assertThat(writer.arms.single().params).isEqualTo(ToolParams.Summarize)
        }
    }

    private fun presenter(kind: RoomToolKind, toolId: String? = null, store: FakeAgentsStore = this.store, toolsRoom: ToolsRoom = ToolsRoom.of(room)) =
        ToolFormPresenter(toolsRoom, AN_AGENT, kind, toolId, navigator, edits.receiveAsFlow(), store, writer, aiConsent, rules)

    private companion object {
        val MEMBER_SCOPES = setOf(ToolFormScope.SpecificSenders, ToolFormScope.EveryoneExcept)
    }
}
