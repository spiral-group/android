/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.inroom

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.api.AgentToolsTarget
import io.element.android.features.roomtools.api.ToolEdit
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.features.roomtools.test.FakeRoomToolsWriter
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomTool
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolAppliesToViewer
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.api.tools.ToolRow
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.libraries.agents.api.tools.ToolRowTap
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.AN_AGENT_USER_ID
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.agents.test.anAgentRoom
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** G3: the agent's tools in one chat open, as the chat's own tools list opens them, and «Add a tool» opens the kinds (iOS 1.0.4). */
class AgentInRoomToolsTest {
    private val room = RoomId("!club:spiral.md")
    private val ownerDm = RoomId("!dm:spiral.md")

    // The agent's read model sends ids in lower case; the room's read as the server wrote them
    private val simplify = AgentRoomTool("t1", RoomToolKind.Simplify, ToolMoment.Messages, AudienceScope.Anyone, persistentListOf())
    private val summary = AgentRoomTool("t2", RoomToolKind.CallSummary, ToolMoment.Calls, AudienceScope.Anyone, persistentListOf())
    private val roomSimplify = aRoomTool(id = "T1", kind = RoomToolKind.Simplify)
    private val roomSummary = aRoomTool(id = "t2", kind = RoomToolKind.CallSummary)
    private val rowOfTheRoom = ToolRow(ToolLabel(RoomToolKind.Simplify), ToolRowSubtitle.RunsNotEditable(ToolMoment.Messages, AudienceScope.Anyone))

    private val toolsResource = AgentsResource.RoomTools(room)
    private val catalogResource = AgentsResource.ToolsCatalog(AN_AGENT_ID, room)
    private val agentResource = AgentsResource.Agent(AN_AGENT_ID)

    private val reads = mutableMapOf<AgentsResource<*>, CompletableDeferred<Unit>>()
    private val store = FakeAgentsStore(rereadResult = { resource -> reads[resource]?.await() })
    private val writer = FakeRoomToolsWriter()
    private val rowsAskedWith = mutableListOf<List<String>?>()
    private var tap: (RoomTool) -> ToolRowTap = { ToolRowTap.EditForm(it.toolKind!!) }
    private val rules = FakeRoomToolsRules(
        ownToolRowResult = { tool, kinds ->
            rowsAskedWith += kinds
            if (tool == roomSimplify) rowOfTheRoom else ToolRow(ToolLabel(tool.toolKind), ToolRowSubtitle.Unavailable)
        },
        toolTapResult = { tool, isMine, _ -> if (isMine) tap(tool) else ToolRowTap.Detail },
    )
    private val client = FakeMatrixClient(
        roomListService = FakeRoomListService(
            allRooms = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(aRoomSummary(roomId = room, name = "Book club"))))
        )
    ).apply { givenFindDmResult(Result.success(ownerDm)) }
    private val opened = mutableListOf<AgentToolsTarget>()
    private val navigator = object : AgentInRoomNavigator {
        override fun openChat(roomId: RoomId) = Unit

        override fun openTools(target: AgentToolsTarget) {
            opened += target
        }

        override fun close() = Unit
    }

    @Test
    fun `the rows are placeholders until the room's read and its catalog answered, then the room's own list's words`() = runTest {
        givenAgent()
        val toolsRead = CompletableDeferred<Unit>().also { reads[toolsResource] = it }
        val catalogRead = CompletableDeferred<Unit>().also { reads[catalogResource] = it }
        createPresenter().testOnScreen {
            assertThat(loaded().isLoadingTools).isTrue()
            store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
            toolsRead.complete(Unit)
            // One read answered is not both
            assertThat(loaded().isLoadingTools).isTrue()
            store.givenLoaded(catalogResource, aCatalog("simplify"))
            catalogRead.complete(Unit)
            val drawn = loaded()
            assertThat(drawn.isLoadingTools).isFalse()
            assertThat(drawn.tools.map { it.row }).containsExactly(rowOfTheRoom, ToolRow(ToolLabel(RoomToolKind.CallSummary), ToolRowSubtitle.Unavailable))
                .inOrder()
            assertThat(rowsAskedWith.last()).containsExactly("simplify")
        }
    }

    @Test
    fun `a failed room read, or a tool it doesn't list, keeps the agent's read model's words`() = runTest {
        givenAgent()
        store.givenRead(toolsResource, AgentsRead.Failed(AgentsError.Server(403)))
        createPresenter().testOnScreen {
            val failed = loaded()
            assertThat(failed.isLoadingTools).isFalse()
            assertThat(failed.tools).containsExactly(AgentInRoomTool(simplify, row = null), AgentInRoomTool(summary, row = null)).inOrder()
            store.givenLoaded(toolsResource, aRead(roomSimplify))
            assertThat(loaded().tools).containsExactly(AgentInRoomTool(simplify, rowOfTheRoom), AgentInRoomTool(summary, row = null)).inOrder()
        }
    }

    @Test
    fun `a tap reads both again with a spinner on its row and nothing else tappable, then opens an editable tool's form`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        createPresenter().testOnScreen {
            val state = awaitLast()
            val toolsBefore = store.reread.count { it == toolsResource }
            val catalogBefore = store.reread.count { it == catalogResource }
            val toolsRead = CompletableDeferred<Unit>().also { reads[toolsResource] = it }
            state.eventSink(AgentInRoomEvent.SelectTool("t1"))
            val opening = awaitLast()
            assertThat(opening.openingToolId).isEqualTo("t1")
            opening.eventSink(AgentInRoomEvent.SelectTool("t2"))
            opening.eventSink(AgentInRoomEvent.AddTool)
            assertThat(awaitLast().openingToolId).isEqualTo("t1")
            assertThat(opened).isEmpty()
            toolsRead.complete(Unit)
            assertThat(awaitLast().openingToolId).isNull()
            assertThat(store.reread.count { it == toolsResource }).isEqualTo(toolsBefore + 1)
            assertThat(store.reread.count { it == catalogResource }).isEqualTo(catalogBefore + 1)
            // The room read's own id goes to the form, the one the arm replaces
            assertThat(opened).containsExactly(AgentToolsTarget(AN_AGENT_ID, room, ToolEdit(RoomToolKind.Simplify, "T1")))
        }
    }

    @Test
    fun `the call translation opens its own page through the tools' screens`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        tap = { ToolRowTap.CallTranslation }
        createPresenter().testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            assertThat(awaitLast().dialog).isNull()
            assertThat(opened).containsExactly(AgentToolsTarget(AN_AGENT_ID, room, ToolEdit(RoomToolKind.LiveTranslate, "T1")))
        }
    }

    @Test
    fun `a tool that can't be edited here says why and offers only Turn off, which turns it off and reads the chats again`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        val cases = listOf(
            ToolRowTap.UnavailableDialog to AgentToolDialog.Unavailable("T1"),
            ToolRowTap.NeedsUpdateDialog to AgentToolDialog.NeedsUpdate("T1"),
            ToolRowTap.NotEditableHereDialog to AgentToolDialog.NotEditableHere("T1"),
        )
        createPresenter().testOnScreen {
            cases.forEach { (answer, dialog) ->
                tap = { answer }
                awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
                assertThat(awaitLast().dialog).isEqualTo(dialog)
                awaitLast().eventSink(AgentInRoomEvent.DismissDialog)
                assertThat(awaitLast().dialog).isNull()
            }
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            val asking = awaitLast()
            val before = store.reread.count { it == agentResource }
            asking.eventSink(AgentInRoomEvent.TurnOff)
            val after = awaitLast()
            assertThat(after.dialog).isNull()
            assertThat(writer.turnOffs).containsExactly("T1")
            assertThat(store.reread.count { it == agentResource }).isEqualTo(before + 1)
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `a refused turn off says why, and the chats are read again, as a tool already gone refuses`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify))
        writer.turnOffResult = ToolWriteResult.Refused(ToolWriteError.Forbidden)
        tap = { ToolRowTap.UnavailableDialog }
        createPresenter().testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            val before = store.reread.count { it == agentResource }
            awaitLast().eventSink(AgentInRoomEvent.TurnOff)
            assertThat(awaitLast().dialog).isEqualTo(AgentToolDialog.TurnOffFailed(ToolWriteError.Forbidden))
            assertThat(store.reread.count { it == agentResource }).isEqualTo(before + 1)
        }
    }

    @Test
    fun `a tap whose read failed again can't be opened from an older read, as on iOS`() = runTest {
        givenAgent()
        // The core marks a read that failed again stale, and keeps its last value
        store.givenLoaded(toolsResource, aRead(roomSimplify), isStale = true)
        createPresenter().testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            assertThat(awaitLast().dialog).isEqualTo(AgentToolDialog.ToolUnavailable)
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `no tap opens anything while a dialog is up or the agent is being taken out`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        tap = { ToolRowTap.NotEditableHereDialog }
        createPresenter(repository = FakeAgentsRepository(leaveRoomResult = { _, _ -> AgentsResult.Failure(AgentsError.Transport) })).testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            assertThat(awaitLast().dialog).isEqualTo(AgentToolDialog.NotEditableHere("T1"))
            val reads = store.reread.count { it == toolsResource }
            tap = { ToolRowTap.EditForm(it.toolKind!!) }
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t2"))
            awaitLast().eventSink(AgentInRoomEvent.AddTool)
            assertThat(awaitLast().dialog).isEqualTo(AgentToolDialog.NotEditableHere("T1"))
            awaitLast().eventSink(AgentInRoomEvent.DismissDialog)
            val idle = awaitLast()
            idle.eventSink(AgentInRoomEvent.Remove)
            val confirming = awaitLast()
            // The taps right after Confirm find the removal on its way
            confirming.eventSink(AgentInRoomEvent.ConfirmRemove)
            confirming.eventSink(AgentInRoomEvent.SelectTool("t2"))
            confirming.eventSink(AgentInRoomEvent.AddTool)
            awaitLast()
            assertThat(store.reread.count { it == toolsResource }).isEqualTo(reads)
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `while a tool turns off its row waits and no other tap opens anything`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        val answered = CompletableDeferred<Unit>()
        writer.turnOffWait = { answered.await() }
        tap = { ToolRowTap.UnavailableDialog }
        createPresenter().testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            val asking = awaitLast()
            asking.eventSink(AgentInRoomEvent.TurnOff)
            val turningOff = awaitLast()
            assertThat(turningOff.openingToolId).isEqualTo("T1")
            val reads = store.reread.count { it == toolsResource }
            turningOff.eventSink(AgentInRoomEvent.SelectTool("t2"))
            turningOff.eventSink(AgentInRoomEvent.AddTool)
            assertThat(awaitLast().dialog).isNull()
            assertThat(store.reread.count { it == toolsResource }).isEqualTo(reads)
            answered.complete(Unit)
            assertThat(awaitLast().openingToolId).isNull()
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `after a turn off, a slow read again of the chats shows placeholders past a moment, then the list unlocks`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        tap = { ToolRowTap.UnavailableDialog }
        createPresenter().testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            val agentRead = CompletableDeferred<Unit>().also { reads[agentResource] = it }
            awaitLast().eventSink(AgentInRoomEvent.TurnOff)
            // The write answered at once; the read of the agent's chats hangs, as on a slow network
            val quick = loaded()
            assertThat(quick.isRereadingTools).isFalse()
            delay(300)
            val working = awaitLast()
            assertThat((working.content as AgentInRoomContent.Loaded).isRereadingTools).isTrue()
            assertThat(working.openingToolId).isEqualTo("T1")
            agentRead.complete(Unit)
            val done = awaitLast()
            assertThat((done.content as AgentInRoomContent.Loaded).isRereadingTools).isFalse()
            assertThat(done.openingToolId).isNull()
        }
    }

    @Test
    fun `back from Add a tool, a turn off before its read answered keeps the placeholders until the last read answered`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        tap = { ToolRowTap.UnavailableDialog }
        val presenter = createPresenter()
        presenter.testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.AddTool)
            awaitLast()
        }
        val backRead = CompletableDeferred<Unit>().also { reads[agentResource] = it }
        presenter.testOnScreen {
            // Back from Add a tool, nothing waits: a row opens its dialog, and its turn off reads the agent's chats again too
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            val turnOffRead = CompletableDeferred<Unit>().also { reads[agentResource] = it }
            awaitLast().eventSink(AgentInRoomEvent.TurnOff)
            delay(300)
            assertThat(loaded().isRereadingTools).isTrue()
            backRead.complete(Unit)
            delay(300)
            assertThat(loaded().isRereadingTools).isTrue()
            turnOffRead.complete(Unit)
            val done = awaitLast()
            assertThat((done.content as AgentInRoomContent.Loaded).isRereadingTools).isFalse()
            assertThat(done.openingToolId).isNull()
        }
    }

    @Test
    fun `a quick read again after a turn off never shows the placeholders`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        tap = { ToolRowTap.UnavailableDialog }
        createPresenter().testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            awaitLast().eventSink(AgentInRoomEvent.TurnOff)
            delay(300)
            val states = cancelAndConsumeRemainingEvents().filterIsInstance<app.cash.turbine.Event.Item<AgentInRoomState>>().map { it.value }
            assertThat(states.mapNotNull { (it.content as? AgentInRoomContent.Loaded)?.isRereadingTools }).doesNotContain(true)
        }
    }

    @Test
    fun `back from a tool's form, its row waits and nothing else opens until the agent's chats are read again, a turned off tool gone`() =
        runTest {
            givenAgent()
            store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
            val presenter = createPresenter()
            presenter.testOnScreen {
                awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
                awaitLast()
                assertThat(opened).hasSize(1)
            }
            // Turned off in the form: the server holds it no more, and the page's read still does until it is read again
            val agentRead = CompletableDeferred<Unit>().also { reads[agentResource] = it }
            presenter.testOnScreen {
                // From the first frame on
                assertThat(awaitItem().openingToolId).isEqualTo("T1")
                val back = awaitLast()
                assertThat(back.openingToolId).isEqualTo("T1")
                assertThat(loaded().tools.map { it.tool.id }).containsExactly("t1", "t2").inOrder()
                back.eventSink(AgentInRoomEvent.SelectTool("t1"))
                back.eventSink(AgentInRoomEvent.SelectTool("t2"))
                back.eventSink(AgentInRoomEvent.AddTool)
                back.eventSink(AgentInRoomEvent.Remove)
                val waiting = awaitLast()
                assertThat(waiting.dialog).isNull()
                assertThat(waiting.remove).isEqualTo(AgentInRoomRemove.Idle)
                assertThat(opened).hasSize(1)
                store.givenLoaded(
                    agentResource,
                    anAgentPage(rooms = listOf(anAgentRoom(roomId = room, tools = persistentListOf(summary)), anAgentRoom(roomId = ownerDm, isDm = true))),
                )
                agentRead.complete(Unit)
                assertThat(awaitLast().openingToolId).isNull()
                assertThat(loaded().tools.map { it.tool.id }).containsExactly("t2")
            }
        }

    @Test
    fun `a page left while it read again after a tool's form reads again when it shows next, and its rows unlock then`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        val presenter = createPresenter()
        presenter.testOnScreen {
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            awaitLast()
        }
        reads[agentResource] = CompletableDeferred()
        // Back from the form, then into the chat before the read answered
        presenter.testOnScreen {
            assertThat(awaitLast().openingToolId).isEqualTo("T1")
        }
        val before = store.reread.count { it == agentResource }
        reads[agentResource] = CompletableDeferred<Unit>().apply { complete(Unit) }
        presenter.testOnScreen {
            assertThat(awaitLast().openingToolId).isNull()
            assertThat(store.reread.count { it == agentResource }).isEqualTo(before + 1)
        }
    }

    @Test
    fun `while a tool opens, the agent can't be taken out of the chat`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        createPresenter().testOnScreen {
            reads[toolsResource] = CompletableDeferred()
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            val opening = awaitLast()
            assertThat(opening.openingToolId).isEqualTo("t1")
            opening.eventSink(AgentInRoomEvent.Remove)
            assertThat(awaitLast().remove).isEqualTo(AgentInRoomRemove.Idle)
        }
    }

    @Test
    fun `back on the page, the rows drawn before stay drawn while they are read again`() = runTest {
        givenAgent()
        store.givenLoaded(toolsResource, aRead(roomSimplify, roomSummary))
        val presenter = createPresenter()
        presenter.testOnScreen {
            assertThat(loaded().isLoadingTools).isFalse()
        }
        reads[toolsResource] = CompletableDeferred()
        presenter.testOnScreen {
            assertThat(loaded().isLoadingTools).isFalse()
        }
    }

    @Test
    fun `a tool missing from the room's read, no read at all, or the SDK's read-only page can't be opened here`() = runTest {
        givenAgent()
        createPresenter().testOnScreen {
            // No read: a chat the person isn't in can't be read
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            assertThat(awaitLast().dialog).isEqualTo(AgentToolDialog.ToolUnavailable)
            awaitLast().eventSink(AgentInRoomEvent.DismissDialog)
            // Not in the read
            store.givenLoaded(toolsResource, aRead(roomSummary))
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            assertThat(awaitLast().dialog).isEqualTo(AgentToolDialog.ToolUnavailable)
            awaitLast().eventSink(AgentInRoomEvent.DismissDialog)
            // Another person's agent of the same id isn't the person's
            store.givenLoaded(toolsResource, aRead(roomSimplify, isMine = false))
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            assertThat(awaitLast().dialog).isEqualTo(AgentToolDialog.ToolUnavailable)
            awaitLast().eventSink(AgentInRoomEvent.DismissDialog)
            // The SDK's read-only page
            store.givenLoaded(toolsResource, aRead(roomSimplify))
            tap = { ToolRowTap.Detail }
            awaitLast().eventSink(AgentInRoomEvent.SelectTool("t1"))
            assertThat(awaitLast().dialog).isEqualTo(AgentToolDialog.ToolUnavailable)
            // Nothing to turn off there
            awaitLast().eventSink(AgentInRoomEvent.TurnOff)
            assertThat(writer.turnOffs).isEmpty()
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `Add a tool opens the kinds, also with no tools, and back on the page the agent's chats are read again`() = runTest {
        store.givenLoaded(agentResource, anAgentPage(rooms = listOf(anAgentRoom(roomId = room), anAgentRoom(roomId = ownerDm, isDm = true))))
        val presenter = createPresenter()
        presenter.testOnScreen {
            assertThat(loaded().tools).isEmpty()
            awaitLast().eventSink(AgentInRoomEvent.AddTool)
            assertThat(opened).containsExactly(AgentToolsTarget(AN_AGENT_ID, room, edit = null))
        }
        // Showing the first time read nothing again; coming back does
        assertThat(store.reread).doesNotContain(agentResource)
        presenter.testOnScreen {
            awaitLast()
            assertThat(store.reread).contains(agentResource)
        }
    }

    private fun givenAgent() = store.givenLoaded(
        agentResource,
        anAgentPage(
            rooms = listOf(anAgentRoom(roomId = room, tools = persistentListOf(simplify, summary)), anAgentRoom(roomId = ownerDm, isDm = true)),
        ),
    )

    private fun aRead(vararg tools: RoomTool, isMine: Boolean = true) = RoomToolsRead(
        room,
        persistentListOf(RoomToolsAgent(AN_AGENT_ID, AN_AGENT_USER_ID.value, "Ann's assistant", null, isMine, tools.toList().toImmutableList())),
    )

    private fun aCatalog(vararg kinds: String) = ToolCatalog(kinds.toList(), emptyList(), emptyList(), emptySet())

    private fun aRoomTool(id: String, kind: RoomToolKind) = RoomTool(
        rowKey = id,
        id = id,
        kind = kind.name.lowercase(),
        triggerKind = "on_message",
        targetLanguage = null,
        params = null,
        trigger = null,
        appliesToViewer = ToolAppliesToViewer.NotApplicable,
        toolKind = kind,
        moment = ToolMoment.Messages,
    )

    private fun TestScope.createPresenter(
        agentId: AgentId = AN_AGENT_ID,
        repository: FakeAgentsRepository = FakeAgentsRepository(),
    ) = AgentInRoomPresenter(
        agentId = agentId,
        roomId = room,
        navigator = navigator,
        store = store,
        repository = repository,
        matrixClient = client,
        writer = writer,
        rules = rules,
        sessionCoroutineScope = backgroundScope,
    )

    private var last: AgentInRoomState? = null

    private suspend fun AgentInRoomPresenter.testOnScreen(block: suspend TurbineTestContext<AgentInRoomState>.() -> Unit) {
        last = null
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            block()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TurbineTestContext<AgentInRoomState>.loaded(): AgentInRoomContent.Loaded = awaitLast().content as AgentInRoomContent.Loaded

    private suspend fun TurbineTestContext<AgentInRoomState>.awaitLast(): AgentInRoomState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }
}
