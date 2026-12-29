/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.kinds

import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.impl.AN_AGENT
import io.element.android.features.roomtools.impl.OnScreen
import io.element.android.features.roomtools.impl.aCatalog
import io.element.android.features.roomtools.impl.aRead
import io.element.android.features.roomtools.impl.anAgent
import io.element.android.features.roomtools.impl.common.ToolsRoom
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolOffer
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.agents.test.anAgentDetail
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ToolKindsTest {
    @Test
    fun `the kinds are the SDK's offer of the whole catalogue, nothing left out here`() {
        val offered = mutableListOf<List<String>>()
        val rules = FakeRoomToolsRules(offerResult = { available ->
            offered += available
            ToolOffer(emptyList(), listOf(RoomToolKind.Translate, RoomToolKind.Correct), listOf(RoomToolKind.CallRecording), emptyList(), false)
        })
        val read = AgentsRead.Loaded(aCatalog("call_recording", "teleport", "live_translate", "correct", "translate"), isStale = false)

        assertThat(read.toKinds(rules)).isEqualTo(
            KindsContent.Loaded(
                text = persistentListOf(RoomToolKind.Translate, RoomToolKind.Correct),
                calls = persistentListOf(RoomToolKind.CallRecording),
            )
        )
        assertThat(offered.single()).containsExactly("call_recording", "teleport", "live_translate", "correct", "translate").inOrder()
    }

    @Test
    fun `a catalog that waits for the agent to join is joining while it loads, and only then`() {
        val rules = FakeRoomToolsRules(offerResult = { ToolOffer(emptyList(), emptyList(), emptyList(), emptyList(), false) })
        assertThat(AgentsRead.Loading.toKinds(rules, isJoining = true)).isEqualTo(KindsContent.Joining)
        assertThat(AgentsRead.Loading.toKinds(rules, isJoining = false)).isEqualTo(KindsContent.Loading)
        // The answer ends it, a failure too
        assertThat(AgentsRead.Failed(AgentsError.Server(503)).toKinds(rules, isJoining = true)).isEqualTo(KindsContent.Failed)
        assertThat(AgentsRead.Loaded(aCatalog("translate"), isStale = false).toKinds(rules, isJoining = true))
            .isEqualTo(KindsContent.Loaded(persistentListOf(), persistentListOf()))
    }

    @Test
    fun `the agent's name under the title is the held agent page's until the room's read lists the agent, then the room's`() = runTest {
        val store = FakeAgentsStore()
        val rules = FakeRoomToolsRules(offerResult = { ToolOffer(emptyList(), emptyList(), emptyList(), emptyList(), false) })
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = A_ROOM_ID))
        val onScreen = OnScreen<ToolKindsState>()
        onScreen.test(ToolKindsPresenter(ToolsRoom.of(room), AN_AGENT, onPick = {}, store = store, rules = rules, listening = { flowOf(null) })) { screen ->
            // Nothing held, nothing read: no name yet, its line kept by the title
            assertThat(screen.awaitLast(this).agentName).isNull()
            // The agent's page this session read (the agent's page, the Agents tab): known before the join
            store.givenLoaded(AgentsResource.Agent(AN_AGENT), anAgentPage(anAgentDetail(id = AN_AGENT, displayName = "Nova")))
            assertThat(screen.awaitLast(this).agentName).isEqualTo("Nova")
            // The room's read, once it lists the agent, is the newer word: a name held from before a rename gives way to it
            store.givenLoaded(AgentsResource.RoomTools(A_ROOM_ID), aRead(anAgent(name = "Nova Prime")))
            assertThat(screen.awaitLast(this).agentName).isEqualTo("Nova Prime")
        }
    }

    @Test
    fun `with no agent page held, the room's read names the agent once it lists it`() = runTest {
        val store = FakeAgentsStore()
        val rules = FakeRoomToolsRules(offerResult = { ToolOffer(emptyList(), emptyList(), emptyList(), emptyList(), false) })
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = A_ROOM_ID))
        val onScreen = OnScreen<ToolKindsState>()
        onScreen.test(ToolKindsPresenter(ToolsRoom.of(room), AN_AGENT, onPick = {}, store = store, rules = rules, listening = { flowOf(null) })) { screen ->
            store.givenLoaded(AgentsResource.RoomTools(A_ROOM_ID), aRead(anAgent(name = "Nova")))
            assertThat(screen.awaitLast(this).agentName).isEqualTo("Nova")
        }
    }

    @Test
    fun `the kinds screen says the agent is joining while the platform waits for its join, then lists the kinds`() = runTest {
        val store = FakeAgentsStore()
        val catalog = AgentsResource.ToolsCatalog(AN_AGENT, A_ROOM_ID)
        val rules = FakeRoomToolsRules(offerResult = { ToolOffer(emptyList(), listOf(RoomToolKind.Translate), emptyList(), emptyList(), false) })
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = A_ROOM_ID))
        val onScreen = OnScreen<ToolKindsState>()
        onScreen.test(ToolKindsPresenter(ToolsRoom.of(room), AN_AGENT, onPick = {}, store = store, rules = rules, listening = { flowOf(null) })) { screen ->
            assertThat(screen.awaitLast(this).kinds).isEqualTo(KindsContent.Loading)
            // The platform's 503 for an agent not in the room yet: the store's read waits for the join
            store.givenWaitingForTheAgent(catalog, isWaiting = true)
            assertThat(screen.awaitLast(this).kinds).isEqualTo(KindsContent.Joining)
            // The join: the catalog's answer
            store.givenWaitingForTheAgent(catalog, isWaiting = false)
            store.givenLoaded(catalog, aCatalog("translate"))
            assertThat(screen.awaitLast(this).kinds).isEqualTo(KindsContent.Loaded(persistentListOf(RoomToolKind.Translate), persistentListOf()))
        }
    }

    @Test
    fun `the call translation's row says what the chat's calls are heard in, once that is known`() = runTest {
        val store = FakeAgentsStore()
        val kept = MutableStateFlow<String?>("pl")
        val asked = mutableListOf<Pair<AgentId?, String?>>()
        // The SDK's word of the room's tool and the phone's language together
        val rules = FakeRoomToolsRules(callTranslationResult = { _, agentId, language ->
            asked += agentId to language
            CallTranslationTool(language != null, language.orEmpty(), translatesIfNobodyDoes = false, toolId = null, agentId = agentId, isEditable = true)
        })
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = A_ROOM_ID))
        val onScreen = OnScreen<ToolKindsState>()
        onScreen.test(ToolKindsPresenter(ToolsRoom.of(room), AN_AGENT, onPick = {}, store = store, rules = rules, listening = { kept })) { screen ->
            // The chat isn't read yet: the line's place is held, and nothing is said of it
            assertThat(screen.awaitLast(this).listening).isEqualTo(ListeningLine.Reading)
            assertThat(asked).isEmpty()
            store.givenLoaded(AgentsResource.RoomTools(A_ROOM_ID), aRead(anAgent()))
            assertThat(screen.awaitLast(this).listening).isEqualTo(ListeningLine.Known("pl"))
            kept.value = null
            assertThat(screen.awaitLast(this).listening).isEqualTo(ListeningLine.Known(null))
            assertThat(asked.last()).isEqualTo(AN_AGENT to null)
            // Not read is not off, but the row can only say what the tool does
            store.givenRead(AgentsResource.RoomTools(A_ROOM_ID), AgentsRead.Failed(AgentsError.Server(500)))
            assertThat(screen.awaitLast(this).listening).isEqualTo(ListeningLine.Known(null))
        }
    }
}
