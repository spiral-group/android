/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.sheet

import app.cash.turbine.Event
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.impl.ANOTHER_AGENT
import io.element.android.features.roomtools.impl.ANOTHER_AGENT_USER
import io.element.android.features.roomtools.impl.AN_AGENT
import io.element.android.features.roomtools.impl.AN_AGENT_USER
import io.element.android.features.roomtools.impl.OnScreen
import io.element.android.features.roomtools.impl.aCatalog
import io.element.android.features.roomtools.impl.aRead
import io.element.android.features.roomtools.impl.anAgent
import io.element.android.features.roomtools.impl.anOthersTool
import io.element.android.features.roomtools.impl.anOwnTool
import io.element.android.features.roomtools.test.FakeRoomToolsWriter
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolOffer
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolRow
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.libraries.agents.api.tools.ToolRowTap
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.powerlevels.RoomPowerLevels
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID_2
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.defaultRoomPowerLevelValues
import io.element.android.libraries.matrix.test.room.powerlevels.FakeRoomPermissions
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ToolsSheetPresenterTest {
    private val store = FakeAgentsStore()
    private val writer = FakeRoomToolsWriter()
    private var rules = FakeRoomToolsRules()
    private val client = FakeMatrixClient().apply { givenFindDmResult(Result.success(A_ROOM_ID_2)) }
    private val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = A_ROOM_ID).apply { givenUpdateMembersResult {} })
    private val opened = mutableListOf<String>()
    private val navigator = object : ToolsSheetNavigator {
        override fun openForm(agentId: AgentId, kind: RoomToolKind, toolId: String?) {
            opened += "form ${FakeRoomToolsRules.wireOf(kind)} $toolId"
        }

        override fun openKinds(agentId: AgentId) {
            opened += "kinds"
        }

        override fun openDetail(agentId: AgentId, key: String) {
            opened += "detail $key"
        }

        override fun openAddAgent() {
            opened += "add"
        }

        override fun openProfile(userId: UserId) {
            opened += "profile $userId"
        }
    }
    private val onScreen = OnScreen<ToolsSheetState>()
    private val tools = AgentsResource.RoomTools(A_ROOM_ID)
    private val catalog = AgentsResource.ToolsCatalog(AN_AGENT, A_ROOM_ID)

    @Test
    fun `a read that failed with nothing held says so, never no tools, and Retry reads it again`() = runTest {
        store.givenRead(tools, AgentsRead.Failed(AgentsError.Server(500)))
        onScreen.test(presenter()) { screen ->
            val state = screen.awaitLast(this)
            assertThat(state.content).isEqualTo(SheetContent.Failed)
            state.eventSink(ToolsSheetEvent.Retry)
            screen.awaitLast(this)
            assertThat(store.reread).containsExactly(tools)
        }
    }

    @Test
    fun `what is held shows at once, and the sheet reads the room again each time it shows`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()), isStale = false)
        onScreen.test(presenter()) { screen ->
            assertThat(screen.awaitLast(this).content).isInstanceOf(SheetContent.Loaded::class.java)
            assertThat(store.refreshed).contains(tools)
        }
    }

    @Test
    fun `an own agent without tools offers the SDK's quick kinds of its catalogue, never call translation`() = runTest {
        val offered = mutableListOf<List<String>>()
        rules = FakeRoomToolsRules(offerResult = { available ->
            offered += available
            ToolOffer(emptyList(), emptyList(), emptyList(), listOf(RoomToolKind.Translate, RoomToolKind.CallSummary), hasMoreThanQuick = true)
        })
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenLoaded(catalog, aCatalog("live_translate", "simplify", "call_summary", "translate", "teleport"))
        onScreen.test(presenter()) { screen ->
            val group = (screen.awaitLast(this).content as SheetContent.Loaded).yours.single()
            assertThat(group.add).isEqualTo(AddRows.Quick(persistentListOf(RoomToolKind.Translate, RoomToolKind.CallSummary), hasMore = true))
            // Call translation isn't in this version (AD38): the rules never see it offered
            assertThat(offered.last()).containsExactly("simplify", "call_summary", "translate", "teleport").inOrder()
        }
    }

    @Test
    fun `an own agent's catalogue that waits for the agent to join says it is joining, then offers its kinds`() = runTest {
        rules = FakeRoomToolsRules(offerResult = {
            ToolOffer(emptyList(), emptyList(), emptyList(), listOf(RoomToolKind.Translate), hasMoreThanQuick = false)
        })
        store.givenLoaded(tools, aRead(anAgent()))
        onScreen.test(presenter()) { screen ->
            fun add(state: ToolsSheetState) = (state.content as SheetContent.Loaded).yours.single().add
            assertThat(add(screen.awaitLast(this))).isEqualTo(AddRows.CatalogLoading)
            store.givenWaitingForTheAgent(catalog, isWaiting = true)
            assertThat(add(screen.awaitLast(this))).isEqualTo(AddRows.CatalogJoining)
            store.givenWaitingForTheAgent(catalog, isWaiting = false)
            store.givenLoaded(catalog, aCatalog("translate"))
            assertThat(add(screen.awaitLast(this))).isEqualTo(AddRows.Quick(persistentListOf(RoomToolKind.Translate), hasMore = false))
        }
    }

    @Test
    fun `rows and taps get the agent's catalogue kinds, none while it isn't read, and the tap's dialog turns the tool off`() = runTest {
        val given = mutableListOf<List<String>?>()
        rules = FakeRoomToolsRules(
            ownToolRowResult = { tool, available ->
                given += available
                ToolRow(ToolLabel(tool.toolKind), available?.let { ToolRowSubtitle.Unavailable })
            },
            toolTapResult = { _, isMine, available -> if (isMine && available != null) ToolRowTap.UnavailableDialog else ToolRowTap.Detail },
        )
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(anOwnTool("t1", ToolParams.Simplify)))))
        store.givenRead(catalog, AgentsRead.Failed(AgentsError.Server(500)))
        onScreen.test(presenter()) { screen ->
            assertThat((screen.awaitLast(this).content as SheetContent.Loaded).yours.single().tools.single().row.subtitle).isNull()
            assertThat(given.last()).isNull()

            store.givenLoaded(catalog, aCatalog("correct"))
            val state = screen.awaitLast(this)
            assertThat((state.content as SheetContent.Loaded).yours.single().tools.single().row.subtitle).isEqualTo(ToolRowSubtitle.Unavailable)
            assertThat(given.last()).containsExactly("correct")
            state.eventSink(ToolsSheetEvent.OpenTool(AN_AGENT, "t1"))
            val asking = screen.awaitLast(this)
            assertThat(asking.dialog).isEqualTo(SheetDialog.Unavailable(AN_AGENT, "t1"))
            asking.eventSink(ToolsSheetEvent.TurnOff)
            screen.awaitLast(this)
            assertThat(writer.turnOffs).containsExactly("t1")
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `a tool the form can't say asks only to turn it off, and no update is offered`() = runTest {
        // A call translation for some speakers only, armed through the API: the SDK says it can't be changed here
        val live = anOwnTool("live", ToolParams.LiveTranslate("uk"), ToolTrigger.OnVoiceCall(AudienceScope.SpecificSenders(listOf("@b:h"))))
        rules = FakeRoomToolsRules(toolTapResult = { _, _, _ -> ToolRowTap.NotEditableHereDialog })
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(live))))
        onScreen.test(presenter()) { screen ->
            screen.awaitLast(this).eventSink(ToolsSheetEvent.OpenTool(AN_AGENT, "live"))
            val asking = screen.awaitLast(this)
            assertThat(asking.dialog).isEqualTo(SheetDialog.NotEditableHere(AN_AGENT, "live"))
            asking.eventSink(ToolsSheetEvent.TurnOff)
            screen.awaitLast(this)
            assertThat(writer.turnOffs).containsExactly("live")
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `a call translation armed on another device is listed, opens no form, and can be turned off`() = runTest {
        val live = anOwnTool("live", ToolParams.LiveTranslate("uk"), ToolTrigger.OnVoiceCall(AudienceScope.Anyone))
        rules = FakeRoomToolsRules(toolTapResult = { _, _, _ -> ToolRowTap.CallTranslation })
        store.givenLoaded(tools, aRead(anAgent(tools = listOf(live))))
        store.givenLoaded(catalog, aCatalog("live_translate"))
        onScreen.test(presenter()) { screen ->
            val state = screen.awaitLast(this)
            assertThat((state.content as SheetContent.Loaded).yours.single().tools.single().kind).isEqualTo(RoomToolKind.LiveTranslate)
            state.eventSink(ToolsSheetEvent.OpenTool(AN_AGENT, "live"))
            val asking = screen.awaitLast(this)
            assertThat(asking.dialog).isEqualTo(SheetDialog.CallTranslationLater(AN_AGENT, "live"))
            asking.eventSink(ToolsSheetEvent.TurnOff)
            screen.awaitLast(this)
            assertThat(writer.turnOffs).containsExactly("live")
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `someone else's tool opens the read-only page, never the form, and its owner is named from the room`() = runTest {
        val owner = UserId("@alice:matrix.org")
        room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(owner, displayName = "Alice"))))
        store.givenLoaded(
            tools,
            aRead(
                anAgent(),
                anAgent(
                    ANOTHER_AGENT,
                    ANOTHER_AGENT_USER.value,
                    "Juno",
                    isMine = false,
                    owner = owner.value,
                    tools = listOf(anOthersTool(RoomToolKind.Simplify))
                ),
                anAgent(AgentId.of("x"), "@agent-x:matrix.org", "Empty", isMine = false, owner = owner.value),
                anAgent(
                    AgentId.of("co"),
                    "@agent-co:matrix.org",
                    "Company",
                    isMine = false,
                    owner = null,
                    tools = listOf(anOthersTool(RoomToolKind.Correct))
                ),
            ),
        )
        onScreen.test(presenter()) { screen ->
            val state = screen.awaitLast(this)
            val others = (state.content as SheetContent.Loaded).others
            // Others' agents without tools aren't listed
            assertThat(others.map { it.agent.name to it.ownerName }).containsExactly("Juno" to "Alice", "Company" to null).inOrder()
            state.eventSink(ToolsSheetEvent.OpenTool(ANOTHER_AGENT, others.first().tools.single().key))
            screen.awaitLast(this)
            assertThat(opened).containsExactly("detail simplify.0")
        }
    }

    @Test
    fun `is_mine alone makes an agent the person's, also a company agent without an owner`() = runTest {
        store.givenLoaded(tools, aRead(anAgent(owner = null, tools = listOf(anOwnTool("t1", ToolParams.Translate("uk"))))))
        store.givenLoaded(catalog, aCatalog("translate"))
        onScreen.test(presenter()) { screen ->
            val state = screen.awaitLast(this)
            assertThat((state.content as SheetContent.Loaded).yours).hasSize(1)
            state.eventSink(ToolsSheetEvent.OpenTool(AN_AGENT, "t1"))
            screen.awaitLast(this)
            assertThat(opened).containsExactly("form translate t1")
        }
    }

    @Test
    fun `Remove isn't offered in the owner's own chat with the agent, nor while that is unknown`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        client.givenFindDmResult(Result.success(A_ROOM_ID))
        onScreen.test(presenter()) { screen ->
            assertThat((screen.awaitLast(this).content as SheetContent.Loaded).yours.single().canRemove).isFalse()
        }
        client.givenFindDmResult(Result.failure(IllegalStateException("offline")))
        onScreen.test(presenter()) { screen ->
            assertThat((screen.awaitLast(this).content as SheetContent.Loaded).yours.single().canRemove).isFalse()
        }
    }

    @Test
    fun `Remove asks first, and says when the agent couldn't leave`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        writer.removeResult = false
        onScreen.test(presenter()) { screen ->
            val state = screen.awaitLast(this)
            assertThat((state.content as SheetContent.Loaded).yours.single().canRemove).isTrue()
            state.eventSink(ToolsSheetEvent.AskRemove(AN_AGENT))
            val asking = screen.awaitLast(this)
            assertThat(asking.dialog).isEqualTo(SheetDialog.ConfirmRemove(AN_AGENT, "Nova"))
            assertThat(writer.removals).isEmpty()
            asking.eventSink(ToolsSheetEvent.ConfirmRemove)
            assertThat(screen.awaitLast(this).dialog).isEqualTo(SheetDialog.RemoveFailed(AN_AGENT))
            assertThat(writer.removals).containsExactly(AN_AGENT)
        }
    }

    @Test
    fun `Remove is offered for an agent the person has no chat with, which is no error`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        client.givenFindDmResult(Result.success(null))
        onScreen.test(presenter()) { screen ->
            assertThat((screen.awaitLast(this).content as SheetContent.Loaded).yours.single().canRemove).isTrue()
        }
    }

    // «Remove from chat» for a room admin (operator, 2026-12-04; iOS the same): only for someone who may kick and outranks the agent,
    // from their own client. The platform's read has only joined agents: the invited come from the room's members.

    private val juno = anAgent(ANOTHER_AGENT, ANOTHER_AGENT_USER.value, "Juno", isMine = false, owner = "@alice:matrix.org")

    // This server's, the person's: the platform's namespaces are its own registrations
    private val invitedUser = UserId("@agent-pending:server.org")
    private val kicked = mutableListOf<UserId>()

    private fun anAdminsRoom(
        canKick: Boolean = true,
        ownPowerLevel: Long = 100,
        agentPowerLevel: Long = 0,
        isDm: Boolean = false,
        creators: List<UserId> = emptyList(),
        kickResult: Result<Unit> = Result.success(Unit),
    ) = FakeJoinedRoom(
        baseRoom = FakeBaseRoom(roomId = A_ROOM_ID, roomPermissions = FakeRoomPermissions(canKick = canKick)).apply {
            givenUpdateMembersResult {}
            givenRoomInfo(
                aRoomInfo(
                    id = A_ROOM_ID,
                    isDm = isDm,
                    roomCreators = creators,
                    privilegedCreatorRole = creators.isNotEmpty(),
                    roomPowerLevels = RoomPowerLevels(
                        defaultRoomPowerLevelValues(),
                        persistentMapOf(A_SESSION_ID to ownPowerLevel, ANOTHER_AGENT_USER to agentPowerLevel),
                    ),
                )
            )
            givenRoomMembersState(
                RoomMembersState.Ready(
                    persistentListOf(
                        aRoomMember(A_SESSION_ID, powerLevel = ownPowerLevel),
                        aRoomMember(ANOTHER_AGENT_USER, powerLevel = agentPowerLevel),
                        aRoomMember(invitedUser, displayName = "Pending", membership = RoomMembershipState.INVITE),
                        aRoomMember(AN_AGENT_USER),
                    )
                )
            )
        },
        kickUserResult = { userId, _ ->
            kicked += userId
            kickResult
        },
    )

    private fun SheetContent.removable() = (this as SheetContent.Loaded).let { loaded ->
        loaded.others.map { it.agent.name to it.canRemove } + loaded.othersPending.map { it.name to it.canRemove }
    }

    @Test
    fun `someone who may kick is offered Remove from chat on others' agents, one without tools listed for it`() = runTest {
        store.givenLoaded(tools, aRead(anAgent(), juno))
        store.givenOwnership(invitedUser, AgentOwnership.SomeoneElses)
        onScreen.test(presenter(anAdminsRoom())) { screen ->
            assertThat(screen.awaitLast(this).content.removable()).containsExactly("Juno" to true, "Pending" to true).inOrder()
        }
    }

    @Test
    fun `an agent whose Matrix id doesn't parse keeps its row and tools, with neither a profile nor Remove from chat`() = runTest {
        // The SDK keeps such an agent in the read, so the sheet lists it: what goes by the platform's id works, what needs a member doesn't
        val mine = anAgent(AN_AGENT, "assistant nova", tools = listOf(anOwnTool("t1", ToolParams.Translate("uk"))))
        val theirs = anAgent(ANOTHER_AGENT, "agent juno", "Juno", isMine = false, owner = "alice", tools = listOf(anOthersTool(RoomToolKind.Simplify)))
        store.givenLoaded(tools, aRead(mine, theirs))
        store.givenLoaded(catalog, aCatalog("translate"))
        client.givenFindDmResult(Result.success(null))
        onScreen.test(presenter(anAdminsRoom())) { screen ->
            val state = screen.awaitLast(this)
            val loaded = state.content as SheetContent.Loaded
            val own = loaded.yours.single()
            assertThat(own.agent.matrixUserId).isEqualTo("assistant nova")
            assertThat(own.agent.userId).isNull()
            assertThat(own.tools.map { it.key }).containsExactly("t1")
            // Whether this is the owner's own chat with it can't be looked up: unknown is no
            assertThat(own.canRemove).isFalse()
            val other = loaded.others.single()
            assertThat(other.agent.userId).isNull()
            assertThat(other.ownerName).isEqualTo("alice")
            assertThat(other.tools).hasSize(1)
            assertThat(other.canRemove).isFalse()
            state.eventSink(ToolsSheetEvent.OpenTool(AN_AGENT, "t1"))
            screen.awaitLast(this)
            assertThat(opened).containsExactly("form translate t1")
        }
    }

    @Test
    fun `someone else's invited agent comes from the room's members, as the platform lists only joined ones`() = runTest {
        store.givenLoaded(tools, aRead())
        store.givenOwnership(invitedUser, AgentOwnership.SomeoneElses)
        onScreen.test(presenter(anAdminsRoom())) { screen ->
            val loaded = screen.awaitLast(this).content as SheetContent.Loaded
            assertThat(loaded.othersPending).containsExactly(PendingAgent(invitedUser, "Pending", null, canRemove = true))
            assertThat(loaded.yoursPending).isEmpty()
        }
    }

    @Test
    fun `someone who may not kick is offered nothing, and sees neither others' invites nor their agents without tools`() = runTest {
        store.givenLoaded(tools, aRead(juno.copy(tools = persistentListOf(anOthersTool(RoomToolKind.Simplify)))))
        store.givenOwnership(invitedUser, AgentOwnership.SomeoneElses)
        onScreen.test(presenter(anAdminsRoom(canKick = false))) { screen ->
            assertThat(screen.awaitLast(this).content.removable()).containsExactly("Juno" to false)
        }
    }

    @Test
    fun `an agent at the person's power level or above, or the room's creator, is not offered`() = runTest {
        store.givenLoaded(tools, aRead(juno))
        onScreen.test(presenter(anAdminsRoom(ownPowerLevel = 100, agentPowerLevel = 100))) { screen ->
            assertThat(screen.awaitLast(this).content.removable()).isEmpty()
        }
        // An outreach group the agent made: its creator outranks every admin
        onScreen.test(presenter(anAdminsRoom(creators = listOf(ANOTHER_AGENT_USER)))) { screen ->
            assertThat(screen.awaitLast(this).content.removable()).isEmpty()
        }
    }

    @Test
    fun `never in a direct chat, whose other side is the agent`() = runTest {
        store.givenLoaded(tools, aRead(juno))
        onScreen.test(presenter(anAdminsRoom(isDm = true))) { screen ->
            val state = screen.awaitLast(this)
            assertThat(state.content.removable()).isEmpty()
            state.eventSink(ToolsSheetEvent.AskRemoveFromChat(ANOTHER_AGENT_USER))
            assertThat(screen.awaitLast(this).dialog).isNull()
        }
    }

    @Test
    fun `the person's own pending agent is listed in their section, and Remove from chat cancels its invite`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        store.givenOwnership(invitedUser, AgentOwnership.Own(anAgentCard(userId = invitedUser)))
        val room = anAdminsRoom()
        onScreen.test(presenter(room)) { screen ->
            val state = screen.awaitLast(this)
            val loaded = state.content as SheetContent.Loaded
            assertThat(loaded.yoursPending).containsExactly(PendingAgent(invitedUser, "Pending", null, canRemove = true))
            assertThat(loaded.othersPending).isEmpty()
            // The person's joined agent keeps today's Remove, through the platform
            assertThat(loaded.yours.single().canRemove).isTrue()
            state.eventSink(ToolsSheetEvent.AskRemoveFromChat(invitedUser))
            val asking = screen.awaitLast(this)
            assertThat(asking.dialog).isEqualTo(SheetDialog.ConfirmRemoveFromChat(invitedUser, "Pending", isPending = true))
            asking.eventSink(ToolsSheetEvent.ConfirmRemoveFromChat)
            screen.awaitLast(this)
            assertThat(kicked).containsExactly(invitedUser)
            assertThat(writer.removals).isEmpty()
        }
    }

    @Test
    fun `whose an invited agent is, is asked after the person's agents are read again, so a stale read never shows theirs as another's`() =
        runTest {
            lateinit var stale: FakeAgentsStore
            stale = FakeAgentsStore(
                rereadResult = { resource ->
                    if (resource == AgentsResource.Spaces) stale.givenOwnership(invitedUser, AgentOwnership.Own(anAgentCard(userId = invitedUser)))
                },
            )
            stale.givenLoaded(tools, aRead())
            // Read before the agent existed: someone else's
            stale.givenOwnership(invitedUser, AgentOwnership.SomeoneElses)
            onScreen.test(presenter(anAdminsRoom(), agentsStore = stale)) { screen ->
                val loaded = screen.awaitLast(this).content as SheetContent.Loaded
                assertThat(stale.reread).contains(AgentsResource.Spaces)
                assertThat(loaded.othersPending).isEmpty()
                assertThat(loaded.yoursPending.map { it.userId }).containsExactly(invitedUser)
            }
        }

    @Test
    fun `an agent invited while the sheet is open is placed only after the person's agents are read again`() = runTest {
        val newUser = UserId("@agent-new:server.org")
        lateinit var stale: FakeAgentsStore
        stale = FakeAgentsStore(
            rereadResult = { resource ->
                // Only a read made after the agent existed knows it is the person's
                if (resource == AgentsResource.Spaces && stale.reread.count { it == AgentsResource.Spaces } > 1) {
                    stale.givenOwnership(newUser, AgentOwnership.Own(anAgentCard(userId = newUser)))
                }
            },
        )
        stale.givenLoaded(tools, aRead())
        stale.givenOwnership(invitedUser, AgentOwnership.SomeoneElses)
        stale.givenOwnership(newUser, AgentOwnership.SomeoneElses)
        val room = anAdminsRoom()
        onScreen.test(presenter(room, agentsStore = stale)) { screen ->
            assertThat((screen.awaitLast(this).content as SheetContent.Loaded).othersPending.map { it.userId }).containsExactly(invitedUser)
            // WHEN the person makes an agent on another device and it is invited while the sheet is open
            val members = room.membersStateFlow.value.roomMembers().orEmpty()
            room.givenRoomMembersState(
                RoomMembersState.Ready((members + aRoomMember(newUser, displayName = "New", membership = RoomMembershipState.INVITE)).toImmutableList())
            )
            delay(500)
            val states = cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<ToolsSheetState>>().map { it.value.content as SheetContent.Loaded }
            // THEN it is never shown as someone else's, and is the person's once their agents were read again
            assertThat(states.flatMap { it.othersPending }.map { it.userId }).doesNotContain(newUser)
            assertThat(states.last().yoursPending.map { it.userId }).containsExactly(newUser)
            assertThat(stale.reread.count { it == AgentsResource.Spaces }).isEqualTo(2)
        }
    }

    @Test
    fun `Remove from chat asks first, then kicks the joined agent from the person's client and reads the room again`() = runTest {
        store.givenLoaded(tools, aRead(juno))
        onScreen.test(presenter(anAdminsRoom())) { screen ->
            screen.awaitLast(this).eventSink(ToolsSheetEvent.AskRemoveFromChat(ANOTHER_AGENT_USER))
            val asking = screen.awaitLast(this)
            assertThat(asking.dialog).isEqualTo(SheetDialog.ConfirmRemoveFromChat(ANOTHER_AGENT_USER, "Juno", isPending = false))
            assertThat(kicked).isEmpty()
            asking.eventSink(ToolsSheetEvent.ConfirmRemoveFromChat)
            assertThat(screen.awaitLast(this).dialog).isNull()
            assertThat(kicked).containsExactly(ANOTHER_AGENT_USER)
            assertThat(store.reread).contains(tools)
        }
    }

    @Test
    fun `a kick that fails says so`() = runTest {
        store.givenLoaded(tools, aRead(juno))
        onScreen.test(presenter(anAdminsRoom(kickResult = Result.failure(IllegalStateException("forbidden"))))) { screen ->
            screen.awaitLast(this).eventSink(ToolsSheetEvent.AskRemoveFromChat(ANOTHER_AGENT_USER))
            screen.awaitLast(this).eventSink(ToolsSheetEvent.ConfirmRemoveFromChat)
            assertThat(screen.awaitLast(this).dialog).isEqualTo(SheetDialog.RemoveFromChatFailed(ANOTHER_AGENT_USER))
        }
    }

    @Test
    fun `the person's own joined agents keep today's actions, never Remove from chat`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        onScreen.test(presenter(anAdminsRoom())) { screen ->
            val state = screen.awaitLast(this)
            assertThat((state.content as SheetContent.Loaded).others).isEmpty()
            state.eventSink(ToolsSheetEvent.AskRemoveFromChat(AN_AGENT_USER))
            assertThat(screen.awaitLast(this).dialog).isNull()
            assertThat(kicked).isEmpty()
        }
    }

    // «Add agent» is an invite from the person's own client: someone below the room's invite level met a 403 behind a generic error
    // (staging day 2026-12-10, D1)

    private fun aRoom(canInvite: Boolean) = FakeJoinedRoom(
        baseRoom = FakeBaseRoom(roomId = A_ROOM_ID, roomPermissions = FakeRoomPermissions(canInvite = canInvite)).apply { givenUpdateMembersResult {} },
    )

    @Test
    fun `Add agent is not offered to someone the room doesn't let invite, and a tap from a stale screen opens nothing`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        onScreen.test(presenter(aRoom(canInvite = false))) { screen ->
            val state = screen.awaitLast(this)
            assertThat(state.canAddAgent).isFalse()
            state.eventSink(ToolsSheetEvent.AddAgent)
            screen.awaitLast(this)
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `Add agent is offered to someone the room lets invite, and opens the picker`() = runTest {
        store.givenLoaded(tools, aRead(anAgent()))
        onScreen.test(presenter(aRoom(canInvite = true))) { screen ->
            val state = screen.awaitLast(this)
            assertThat(state.canAddAgent).isTrue()
            state.eventSink(ToolsSheetEvent.AddAgent)
            screen.awaitLast(this)
            assertThat(opened).containsExactly("add")
        }
    }

    private fun presenter(joinedRoom: FakeJoinedRoom = room, agentsStore: FakeAgentsStore = store) =
        ToolsSheetPresenter(navigator, joinedRoom, client, agentsStore, writer, rules)
}
