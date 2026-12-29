/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.store

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AgentActivityListResponse
import io.element.android.libraries.agentplatform.api.model.AgentBlocksResponse
import io.element.android.libraries.agentplatform.api.model.AgentDetailResponse
import io.element.android.libraries.agentplatform.api.model.AgentRoomEntryResponse
import io.element.android.libraries.agentplatform.api.model.AgentRoomViewResponse
import io.element.android.libraries.agentplatform.api.model.AgentSpaceDetailResponse
import io.element.android.libraries.agentplatform.api.model.EditAgentRequest
import io.element.android.libraries.agentplatform.api.model.ListAgentSpacesResponse
import io.element.android.libraries.agentplatform.api.model.NotificationsResponse
import io.element.android.libraries.agentplatform.api.rest.NotificationsApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeAgentSpacesApi
import io.element.android.libraries.agentplatform.test.rest.FakeAgentsApi
import io.element.android.libraries.agentplatform.test.rest.FakeNotificationsApi
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.core.AgentsCoreFactory
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.core.ReadVerdict
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.impl.ANOTHER_AGENT_MXID
import io.element.android.libraries.agents.impl.ANOTHER_SPACE_ID
import io.element.android.libraries.agents.impl.AN_AGENT_ID
import io.element.android.libraries.agents.impl.A_SPACE_ID
import io.element.android.libraries.agents.impl.DefaultAgentEditor
import io.element.android.libraries.agents.impl.OWN_AGENT_MXID
import io.element.android.libraries.agents.impl.aBlockedContactResponse
import io.element.android.libraries.agents.impl.aCardResponse
import io.element.android.libraries.agents.impl.aDetailResponse
import io.element.android.libraries.agents.impl.aDirectory
import io.element.android.libraries.agents.impl.aSpaceDetail
import io.element.android.libraries.agents.impl.aSpaceSummary
import io.element.android.libraries.agents.impl.aVisitorMessageResponse
import io.element.android.libraries.agents.impl.anActivityEntry
import io.element.android.libraries.agents.impl.anApprovalResponse
import io.element.android.libraries.agents.impl.asSuccess
import io.element.android.libraries.agents.impl.di.AgentsBindingContainer
import io.element.android.libraries.agents.impl.di.AgentsStores
import io.element.android.libraries.agents.impl.httpFailure
import io.element.android.libraries.agents.impl.mapping.toDetail
import io.element.android.libraries.agents.impl.networkFailure
import io.element.android.libraries.agents.impl.someNotifications
import io.element.android.libraries.agents.test.FakeAgentsCore
import io.element.android.libraries.agents.test.FakeAgentsCoreFactory
import io.element.android.libraries.agents.test.FakeOwnAgents
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.platformsync.test.CoreDelivery
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAgentsStoreTest {
    private val calls = mutableListOf<String>()

    /** The cores hand their effects over on the test's dispatcher, after the step, as the SDK's do from a thread of their own. */
    private val delivery = CoreDelivery.OnDispatcher()
    private val cores = FakeAgentsCoreFactory(delivery = CoreDelivery(delivery))

    private var directory: AgentPlatformResult<ListAgentSpacesResponse> = aDirectory().asSuccess()
    private var spaceDetail: (String) -> AgentPlatformResult<AgentSpaceDetailResponse> = { aSpaceDetail(it).asSuccess() }
    private var readModel: () -> AgentPlatformResult<AgentDetailResponse> = { aDetailResponse().asSuccess() }
    private var rooms: AgentPlatformResult<AgentRoomViewResponse> =
        AgentRoomViewResponse(AN_AGENT_ID, listOf(AgentRoomEntryResponse(emptyList(), "dm", "!dm:spiral.md"))).asSuccess()
    private var notifications: (Long?, String?) -> AgentPlatformResult<NotificationsResponse> = { _, _ -> someNotifications().asSuccess() }
    private var activity: (Long?, String?) -> AgentPlatformResult<AgentActivityListResponse> = { _, _ -> AgentActivityListResponse(emptyList()).asSuccess() }
    private var blocks: (Long?, String?) -> AgentPlatformResult<AgentBlocksResponse> = { _, _ -> AgentBlocksResponse(emptyList()).asSuccess() }

    private val agentId = AgentId.of(AN_AGENT_ID)
    private val own = UserId(OWN_AGENT_MXID)
    private val another = UserId(ANOTHER_AGENT_MXID)

    // Hardening 6b: each session graph, made anew with an activity the system recreates (a font size), had a store of its own, which read
    // the Agents tab again from nothing
    @Test
    fun `a session graph made anew over the same client has the same store, and shows what it holds at once`() = runTest {
        val stores = AgentsStores()
        val client = FakeMatrixClient(sessionCoroutineScope = backgroundScope)
        delivery.dispatcher = StandardTestDispatcher(testScheduler)
        fun ofAGraph() = AgentsBindingContainer.providesDefaultAgentsStore(
            stores = stores,
            matrixClient = client,
            sessionCoroutineScope = backgroundScope,
            dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = false),
            reader = AgentsReader(aClient(), FakeRoomToolsRules(), FakeOwnAgents(), testCoroutineDispatchers()),
            coreFactory = cores,
        )
        val first = ofAGraph()
        first.show(AgentsResource.Spaces)
        settle()

        val again = ofAGraph()
        assertThat(again).isSameInstanceAs(first)
        assertThat(again.read(AgentsResource.Spaces).value).isInstanceOf(AgentsRead.Loaded::class.java)
        assertThat(ofAGraph()).isSameInstanceAs(first)
    }

    // Whose an agent is (W4 § 6.5)

    @Test
    fun `an agent in a space is the owner's`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        assertThat((ownership(store, own) as AgentOwnership.Own).card.id).isEqualTo(agentId)
    }

    @Test
    fun `an answer the core says not to write is not written`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Spaces)
        val notWritten = ReadVerdict(write = false, writeNeedsAction = false, isGone = false)
        cores.latest.scriptedVerdict = { resource, _ -> notWritten.takeIf { resource == AgentsResourceKey.Spaces } }
        settle()
        assertThat(cores.latest.calls).contains(FakeAgentsCore.Call("finish", AgentsResourceKey.Spaces))
        assertThat(store.read(AgentsResource.Spaces).value).isEqualTo(AgentsRead.Loading)
    }

    @Test
    fun `effects handed over from the core's own thread are performed`() = runTest {
        val ownThread = FakeAgentsCoreFactory()
        val store = createStore(coreFactory = ownThread)
        store.show(AgentsResource.Spaces)
        // The read is asked for off the step, on the core's thread; the store performs it on its own dispatcher
        repeat(3) {
            ownThread.delivery.awaitDelivered()
            settle()
        }
        assertThat((ownership(store, own) as AgentOwnership.Own).card.id).isEqualTo(agentId)
    }

    @Test
    fun `an agent in no space is someone else's once every space answered`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        assertThat(ownership(store, another)).isEqualTo(AgentOwnership.SomeoneElses)
    }

    @Test
    fun `whose it is is unknown until the first answer`() = runTest {
        val store = createStore()
        assertThat(ownership(store, own)).isEqualTo(AgentOwnership.Unknown(isReading = true))
        store.show(AgentsResource.Spaces)
        runCurrent()
        assertThat(ownership(store, own)).isEqualTo(AgentOwnership.Unknown(isReading = true))
        settle()
        assertThat(ownership(store, own)).isInstanceOf(AgentOwnership.Own::class.java)
    }

    @Test
    fun `a failed directory is not an answer, and its retry is reading`() = runTest {
        directory = httpFailure(503)
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        assertThat(ownership(store, own)).isEqualTo(AgentOwnership.Unknown(isReading = false))

        directory = aDirectory().asSuccess()
        startFirstRetry()
        assertThat(ownership(store, own)).isEqualTo(AgentOwnership.Unknown(isReading = true))
        assertThat(ownership(store, another)).isEqualTo(AgentOwnership.Unknown(isReading = true))
        settle()
        assertThat(ownership(store, own)).isInstanceOf(AgentOwnership.Own::class.java)
        assertThat(ownership(store, another)).isEqualTo(AgentOwnership.SomeoneElses)
    }

    @Test
    fun `a screen that asks again says it is loading`() = runTest {
        directory = httpFailure(503)
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        assertThat(store.read(AgentsResource.Spaces).value).isEqualTo(AgentsRead.Failed(AgentsError.Server(503)))

        store.refresh(AgentsResource.Spaces)
        assertThat(store.read(AgentsResource.Spaces).value).isEqualTo(AgentsRead.Loading)
        assertThat(ownership(store, own)).isEqualTo(AgentOwnership.Unknown(isReading = true))
    }

    @Test
    fun `the store's own retry leaves the failure up, and Retry during it says it started`() = runTest {
        directory = httpFailure(503)
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        startFirstRetry()
        assertThat(store.read(AgentsResource.Spaces).value).isInstanceOf(AgentsRead.Failed::class.java)
        store.refresh(AgentsResource.Spaces)
        assertThat(store.read(AgentsResource.Spaces).value).isEqualTo(AgentsRead.Loading)
        settle()
        // The read on its way answered for it.
        assertThat(calls.count { it == "directory" }).isEqualTo(2)
    }

    @Test
    fun `a company is neither read nor listed`() = runTest {
        directory = aDirectory(aSpaceSummary(), aSpaceSummary(ANOTHER_SPACE_ID, kind = "company")).asSuccess()
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        assertThat(calls).containsExactly("directory", "space $A_SPACE_ID").inOrder()
        assertThat(spaces(store).spaces.map { it.id }).containsExactly(A_SPACE_ID)
        assertThat(ownership(store, another)).isEqualTo(AgentOwnership.SomeoneElses)
    }

    @Test
    fun `a space that was never read leaves every other agent unknown`() = runTest {
        directory = aDirectory(aSpaceSummary(), aSpaceSummary(ANOTHER_SPACE_ID)).asSuccess()
        spaceDetail = { if (it == A_SPACE_ID) aSpaceDetail(it).asSuccess() else httpFailure(503) }
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        assertThat(spaces(store).isComplete).isFalse()
        assertThat(spaces(store).failedSpaceIds).containsExactly(ANOTHER_SPACE_ID)
        assertThat(spaces(store).spaces.last().agents).isNull()
        assertThat(ownership(store, own)).isInstanceOf(AgentOwnership.Own::class.java)
        assertThat(ownership(store, another)).isEqualTo(AgentOwnership.Unknown(isReading = false))
        // Shown, and read again.
        advanceTimeBy(2.seconds)
        settle()
        assertThat(calls.count { it == "directory" }).isEqualTo(2)
    }

    @Test
    fun `a space that failed again keeps its copy, and is not complete`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        spaceDetail = { httpFailure(503) }
        store.reread(AgentsResource.Spaces)
        assertThat(spaces(store).spaces.single().agents).hasSize(1)
        assertThat(spaces(store).isComplete).isFalse()
        assertThat(ownership(store, own)).isInstanceOf(AgentOwnership.Own::class.java)
        assertThat(ownership(store, another)).isEqualTo(AgentOwnership.Unknown(isReading = false))
    }

    @Test
    fun `a directory that failed after a complete read answers only for what it held`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        directory = httpFailure(503)
        store.reread(AgentsResource.Spaces)
        assertThat(ownership(store, own)).isInstanceOf(AgentOwnership.Own::class.java)
        assertThat(ownership(store, another)).isEqualTo(AgentOwnership.Unknown(isReading = false))
        // What was shown stays.
        assertThat(store.read(AgentsResource.Spaces).value).isInstanceOf(AgentsRead.Loaded::class.java)
    }

    @Test
    fun `an assistant being set up is not someone else's`() = runTest {
        directory = aDirectory(provisioningStatus = "in_progress").asSuccess()
        spaceDetail = { aSpaceDetail(it, agents = emptyList()).asSuccess() }
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        assertThat(ownership(store, own)).isEqualTo(AgentOwnership.Unknown(isReading = false))
    }

    // Composition

    @Test
    fun `an agent is its read model and its rooms`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Agent(agentId))
        settle()
        val page = checkNotNull(store.read(AgentsResource.Agent(agentId)).value.valueOrNull())
        assertThat(page.rooms).hasSize(1)
    }

    @Test
    fun `rooms that fail fail the agent`() = runTest {
        rooms = httpFailure(500)
        val store = createStore()
        store.show(AgentsResource.Agent(agentId))
        settle()
        assertThat(store.read(AgentsResource.Agent(agentId)).value).isEqualTo(AgentsRead.Failed(AgentsError.Server(500)))
    }

    @Test
    fun `an agent that is gone is an answer - the value goes and nothing is tried again`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Agent(agentId))
        settle()
        readModel = { httpFailure(404, "/errors/not-found") }
        store.reread(AgentsResource.Agent(agentId))
        assertThat(store.read(AgentsResource.Agent(agentId)).value).isEqualTo(AgentsRead.Failed(AgentsError.NotFound))
        val before = calls.size
        advanceTimeBy(60.seconds)
        assertThat(calls).hasSize(before)
    }

    @Test
    fun `a row whose Matrix id isn't one is left out, and the rest of the answer stands`() = runTest {
        spaceDetail = { aSpaceDetail(it, agents = listOf(aCardResponse(id = "a0", userId = "assistant"), aCardResponse())).asSuccess() }
        rooms = AgentRoomViewResponse(
            AN_AGENT_ID,
            listOf(AgentRoomEntryResponse(emptyList(), "dm", "room"), AgentRoomEntryResponse(emptyList(), "dm", "!dm:spiral.md")),
        ).asSuccess()
        val store = createStore()
        store.show(AgentsResource.Spaces)
        store.show(AgentsResource.Agent(agentId))
        settle()
        assertThat(spaces(store).cards.map { it.id }).containsExactly(agentId)
        // Read, not failed: nothing is tried again for it.
        assertThat(spaces(store).isComplete).isTrue()
        assertThat(store.read(AgentsResource.Agent(agentId)).value.valueOrNull()?.rooms?.map { it.roomId.value }).containsExactly("!dm:spiral.md")
    }

    @Test
    fun `a blocked person whose id isn't one is listed, and leaves the list`() = runTest {
        blocks = { _, _ -> AgentBlocksResponse(listOf(aBlockedContactResponse("bob"), aBlockedContactResponse("@a:s"))).asSuccess() }
        val resource = AgentsResource.Blocks(agentId)
        val store = createStore()
        store.show(resource)
        settle()
        assertThat(store.read(resource).value.valueOrNull()?.items?.map { it.contactId }).containsExactly("bob", "@a:s").inOrder()
        store.blockRemoved(agentId, "bob")
        assertThat(store.read(resource).value.valueOrNull()?.items?.map { it.contactId }).containsExactly("@a:s")
    }

    // What waits

    @Test
    fun `a hub's answer and a badge's answer of one moment are one value`() = runTest {
        notifications = { limit, _ ->
            someNotifications(
                approvals = listOf(anApprovalResponse()),
                visitors = listOf(aVisitorMessageResponse()),
                activity = if (limit == 1L) emptyList() else listOf(anActivityEntry("row")),
                unseenCount = limit ?: 0,
            ).asSuccess()
        }
        val store = createStore()
        assertThat(store.needsActionCount.value).isNull()
        store.show(AgentsResource.HubActivity)
        settle()
        val fromHub = store.read(AgentsResource.NeedsAction).value
        // The visitors' entries don't count.
        assertThat(store.needsActionCount.value).isEqualTo(1)

        store.show(AgentsResource.NeedsAction)
        store.reread(AgentsResource.NeedsAction)
        assertThat(store.read(AgentsResource.NeedsAction).value).isEqualTo(fromHub)
        assertThat(calls).containsExactly("notifications 25 null", "notifications 1 null").inOrder()
    }

    @Test
    fun `a failed read of what waits is no zero`() = runTest {
        notifications = { _, _ -> networkFailure() }
        val store = createStore()
        store.show(AgentsResource.NeedsAction)
        settle()
        assertThat(store.needsActionCount.value).isNull()
    }

    @Test
    fun `a visitor's entry goes at once and comes back in its place`() = runTest {
        notifications = { _, _ -> someNotifications(visitors = listOf(aVisitorMessageResponse("m1"), aVisitorMessageResponse("m2"))).asSuccess() }
        val store = createStore()
        store.show(AgentsResource.NeedsAction)
        settle()
        val message = checkNotNull(store.read(AgentsResource.NeedsAction).value.valueOrNull()).visitors.first()
        store.visitorMessageRemoved("m1")
        assertThat(visitors(store)).containsExactly("m2")
        store.visitorMessageRestored(message)
        store.visitorMessageRestored(message)
        assertThat(visitors(store)).containsExactly("m1", "m2")
    }

    // Own edits

    @Test
    fun `an own edit shows at once, and a read that left before it does not write`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Agent(agentId))
        store.show(AgentsResource.Spaces)
        settle()

        store.refresh(AgentsResource.Agent(agentId))
        runCurrent()
        readModel = { aDetailResponse(displayName = "Bella").asSuccess() }
        spaceDetail = { aSpaceDetail(it, agents = listOf(aCardResponse(displayName = "Bella", roomCount = 5))).asSuccess() }
        // The read on its way answers the old name.
        val older = aDetailResponse(displayName = "Older").asSuccess()
        val newer = readModel
        readModel = { older.also { readModel = newer } }
        store.agentEdited(checkNotNull(aDetailResponse(displayName = "Bella").toDetail()))
        assertThat(agentName(store)).isEqualTo("Bella")
        val card = spaces(store).cards.single()
        assertThat(card.displayName).isEqualTo("Bella")
        // Its counts stay until the spaces are read.
        assertThat(card.roomCount).isEqualTo(2)

        // Never the older copy, also between the two answers.
        val seen = mutableListOf<String?>()
        backgroundScope.launch { store.read(AgentsResource.Agent(agentId)).collect { seen += it.valueOrNull()?.detail?.displayName } }
        settle()
        assertThat(seen.toSet()).containsExactly("Bella")
        assertThat(spaces(store).cards.single().roomCount).isEqualTo(5)
    }

    @Test
    fun `an edit made in a call, outside a session graph, is what the screens hold`() = runTest {
        val stores = AgentsStores()
        val matrixClient = FakeMatrixClient(sessionCoroutineScope = backgroundScope)
        val edits = mutableListOf<EditAgentRequest>()
        val edited = FakeAgentPlatformClient(
            agentSpaces = FakeAgentSpacesApi(editAgentResult = { _, request ->
                edits += request
                aDetailResponse(displayName = "Resumed").asSuccess()
            }),
        )
        val editor = DefaultAgentEditor({ edited }, stores)
        // No screen of the session yet: the edit goes, and nothing is held
        assertThat(editor.edit(matrixClient, agentId, AgentEdit(isPaused = false))).isEqualTo(AgentsResult.Success(Unit))

        val store = stores.of(matrixClient) { createStore() }
        store.show(AgentsResource.Agent(agentId))
        settle()
        assertThat(agentName(store)).isNotEqualTo("Resumed")
        assertThat(editor.edit(matrixClient, agentId, AgentEdit(isPaused = false))).isEqualTo(AgentsResult.Success(Unit))
        assertThat(agentName(store)).isEqualTo("Resumed")
        assertThat(edits).containsExactly(EditAgentRequest(paused = false), EditAgentRequest(paused = false))
    }

    @Test
    fun `the person invited back reads the agent reachable at once, and a read that left before does not undo it`() = runTest {
        readModel = { aDetailResponse(ownerDmReachable = false, ownerDmRoomId = "!left:spiral.md").asSuccess() }
        val store = createStore()
        store.show(AgentsResource.Agent(agentId))
        settle()
        assertThat(isOwnerDmReachable(store)).isFalse()

        store.refresh(AgentsResource.Agent(agentId))
        runCurrent()
        // The read on its way answers from before the invite; the next one after it.
        val newer = { aDetailResponse(ownerDmReachable = true, ownerDmRoomId = repairedDm.value).asSuccess() }
        readModel = { aDetailResponse(ownerDmReachable = false, ownerDmRoomId = "!left:spiral.md").asSuccess().also { readModel = newer } }
        store.ownerDmInvited(agentId, repairedDm)
        assertThat(isOwnerDmReachable(store)).isTrue()
        // The room the platform answered is the owner DM Message opens now, not the one the person left
        assertThat(store.read(AgentsResource.Agent(agentId)).value.valueOrNull()?.detail?.ownerDmRoomId).isEqualTo(repairedDm)
        val seen = mutableListOf<Boolean?>()
        backgroundScope.launch { store.read(AgentsResource.Agent(agentId)).collect { seen += it.valueOrNull()?.detail?.isOwnerDmReachable } }
        settle()
        assertThat(seen.toSet()).containsExactly(true)
    }

    @Test
    fun `an invite back whose room this build can't read leaves no owner DM named, not the one the person left`() = runTest {
        readModel = { aDetailResponse(ownerDmReachable = false, ownerDmRoomId = "!left:spiral.md").asSuccess() }
        val store = createStore()
        store.show(AgentsResource.Agent(agentId))
        settle()
        assertThat(store.read(AgentsResource.Agent(agentId)).value.valueOrNull()?.detail?.ownerDmRoomId).isEqualTo(RoomId("!left:spiral.md"))
        store.ownerDmInvited(agentId, null)
        assertThat(isOwnerDmReachable(store)).isTrue()
        assertThat(store.read(AgentsResource.Agent(agentId)).value.valueOrNull()?.detail?.ownerDmRoomId).isNull()
    }

    @Test
    fun `a page on screen reads the owner DM's new room at the next catch-up`() = runTest {
        // The platform says a change of owner_dm_room_id with `agent.updated` (backend 16455e68): the stream makes what is shown stale and
        // it is read again, so Message opens the new room without the page being left. The fake core's catch-up stands for the stream.
        readModel = { aDetailResponse(ownerDmRoomId = "!first:spiral.md").asSuccess() }
        val store = createStore()
        store.show(AgentsResource.Agent(agentId))
        settle()
        assertThat(store.read(AgentsResource.Agent(agentId)).value.valueOrNull()?.detail?.ownerDmRoomId).isEqualTo(RoomId("!first:spiral.md"))

        readModel = { aDetailResponse(ownerDmRoomId = "!moved:spiral.md").asSuccess() }
        cores.latest.markEverythingStale()
        settle()
        assertThat(store.read(AgentsResource.Agent(agentId)).value.valueOrNull()?.detail?.ownerDmRoomId).isEqualTo(RoomId("!moved:spiral.md"))
    }

    @Test
    fun `the page held of an agent is found by its Matrix id, and none is made up`() = runTest {
        val store = createStore()
        assertThat(store.heldDetail(UserId(OWN_AGENT_MXID))).isNull()
        store.show(AgentsResource.Agent(agentId))
        settle()
        assertThat(store.heldDetail(UserId(OWN_AGENT_MXID))?.id).isEqualTo(agentId)
        assertThat(store.heldDetail(UserId("@assistant-other:spiral.md"))).isNull()
    }

    @Test
    fun `an agent not held gets no reachability made up`() = runTest {
        val store = createStore()
        store.ownerDmInvited(agentId, repairedDm)
        settle()
        assertThat(store.read(AgentsResource.Agent(agentId)).value.valueOrNull()).isNull()
    }

    // Paged lists

    @Test
    fun `the next page is appended without the rows already held, and a reread keeps the length`() = runTest {
        activity = { limit, cursor ->
            val from = cursor?.toInt() ?: 0
            AgentActivityListResponse(
                // A row came in above: the last one of the first page comes again.
                items = List(checkNotNull(limit).toInt()) { anActivityEntry("r${from + it - if (from > 0) 1 else 0}") },
                nextCursor = "${from + limit.toInt()}",
            ).asSuccess()
        }
        val resource = AgentsResource.Activity(agentId, ActivityFilter.Failed)
        val store = createStore()
        assertThat(store.loadMore(resource)).isEqualTo(AgentsResult.Success(Unit))
        store.show(resource)
        settle()
        assertThat(store.loadMore(resource)).isEqualTo(AgentsResult.Success(Unit))
        val page = checkNotNull(store.read(resource).value.valueOrNull())
        assertThat(page.items).hasSize(49)
        assertThat(page.nextCursor).isEqualTo("50")
        assertThat(calls).containsExactly("activity failed 25 null", "activity failed 25 25").inOrder()

        store.reread(resource)
        assertThat(calls.last()).isEqualTo("activity failed 49 null")
    }

    @Test
    fun `two who ask for the next page ask for one, and a failed one keeps the list`() = runTest {
        blocks = { _, cursor ->
            if (cursor == null) AgentBlocksResponse(listOf(aBlockedContactResponse("@a:s")), "next").asSuccess() else networkFailure()
        }
        val resource = AgentsResource.Blocks(agentId)
        val store = createStore()
        store.show(resource)
        settle()
        val first = async { store.loadMore(resource) }
        val second = async { store.loadMore(resource) }
        assertThat(first.await()).isEqualTo(AgentsResult.Failure(AgentsError.Transport))
        assertThat(second.await()).isEqualTo(AgentsResult.Failure(AgentsError.Transport))
        assertThat(calls).containsExactly("blocks 50 null", "blocks 50 next").inOrder()
        assertThat(store.read(resource).value.valueOrNull()?.items).hasSize(1)

        blocks = { _, _ -> AgentBlocksResponse(listOf(aBlockedContactResponse("@a:s"), aBlockedContactResponse("@b:s"))).asSuccess() }
        store.loadMore(resource)
        assertThat(store.read(resource).value.valueOrNull()?.items?.map { it.contactId }).containsExactly("@a:s", "@b:s").inOrder()
        store.blockRemoved(agentId, "@a:s")
        assertThat(store.read(resource).value.valueOrNull()?.items?.map { it.contactId }).containsExactly("@b:s")
    }

    @Test
    fun `a page after a list that was read anew meanwhile is asked for again`() = runTest {
        var top = "t1"
        activity = { _, cursor ->
            when (cursor) {
                null -> AgentActivityListResponse(listOf(anActivityEntry(top)), "after $top")
                else -> AgentActivityListResponse(listOf(anActivityEntry("page $cursor")), null)
            }.asSuccess()
        }
        val resource = AgentsResource.Activity(agentId, ActivityFilter.All)
        val store = createStore()
        store.show(resource)
        settle()
        top = "t2"
        // The reread answers before the page does.
        store.refresh(resource)
        val page = async { store.loadMore(resource) }
        page.await()
        val items = store.read(resource).value.valueOrNull()?.items?.map { it.id }
        assertThat(items).containsExactly("t2", "page after t2").inOrder()
    }

    // Shown, retried, stale

    @Test
    fun `what nobody shows is not read by a catch-up, and the last who leaves ends the retries`() = runTest {
        directory = networkFailure()
        val store = createStore()
        val first = store.show(AgentsResource.Spaces)
        val second = store.show(AgentsResource.Spaces)
        settle()
        assertThat(calls).hasSize(1)
        first.close()
        // Closing twice isn't leaving for someone else.
        first.close()
        advanceTimeBy(2.seconds)
        settle()
        assertThat(calls).hasSize(2)
        second.close()
        advanceTimeBy(60.seconds)
        cores.latest.markEverythingStale()
        settle()
        assertThat(calls).hasSize(2)
        store.show(AgentsResource.Spaces)
        settle()
        assertThat(calls).hasSize(3)
    }

    @Test
    fun `what is shown is read again by a catch-up and after a spent retry by the foreground`() = runTest {
        val store = createStore()
        store.show(AgentsResource.NeedsAction)
        settle()
        cores.latest.markEverythingStale()
        settle()
        assertThat(calls).hasSize(2)

        notifications = { _, _ -> networkFailure() }
        cores.latest.markEverythingStale()
        advanceTimeBy(120.seconds)
        assertThat(calls).hasSize(2 + 4)
        cores.latest.rereadStaleShown()
        settle()
        assertThat(calls).hasSize(2 + 5)
    }

    @Test
    fun `the line is the core's, and follows it`() = runTest {
        val store = createStore()
        store.show(AgentsResource.NeedsAction)
        settle()
        assertThat(store.syncLine.value).isNull()
        // The stream changes it with no call of the store's.
        cores.latest.status = SyncLine.NoConnection
        runCurrent()
        assertThat(store.syncLine.value).isEqualTo(SyncLine.NoConnection)
        cores.latest.status = SyncLine.Updating
        runCurrent()
        assertThat(store.syncLine.value).isEqualTo(SyncLine.Updating)
        cores.latest.status = null
        runCurrent()
        assertThat(store.syncLine.value).isNull()
    }

    @Test
    fun `a read that breaks is answered`() = runTest {
        readModel = { error("a bug") }
        val store = createStore()
        store.show(AgentsResource.Agent(agentId))
        settle()
        assertThat(store.read(AgentsResource.Agent(agentId)).value).isEqualTo(AgentsRead.Failed(AgentsError.Transport))
        readModel = { aDetailResponse().asSuccess() }
        store.reread(AgentsResource.Agent(agentId))
        assertThat(store.read(AgentsResource.Agent(agentId)).value).isInstanceOf(AgentsRead.Loaded::class.java)
    }

    @Test
    fun `a request leaves when the step that asked for it is over`() = runTest {
        var isLockFree = false
        lateinit var store: DefaultAgentsStore
        // The store reads on an unconfined dispatcher: once the core delivers the read, the request starts at once, after the step.
        val notifications = object : NotificationsApi by FakeNotificationsApi() {
            override suspend fun getNotifications(limit: Long?, cursor: String?): AgentPlatformResult<NotificationsResponse> {
                val other = Thread { store.read(AgentsResource.Spaces) }.apply { start() }
                other.join(2_000)
                isLockFree = !other.isAlive
                return someNotifications().asSuccess()
            }
        }
        store = createStore(client = FakeAgentPlatformClient(notifications = notifications), unconfined = true)
        store.show(AgentsResource.NeedsAction)
        // The core hands the read over after the step, as the SDK's does
        runCurrent()
        assertThat(isLockFree).isTrue()
    }

    // The session's end

    @Test
    fun `the end of the session's screens drops everything, and a late answer too`() = runTest {
        notifications = { _, _ -> someNotifications(approvals = listOf(anApprovalResponse())).asSuccess() }
        val store = createStore()
        val shown = store.show(AgentsResource.Spaces)
        store.show(AgentsResource.NeedsAction)
        settle()
        val spaces = store.read(AgentsResource.Spaces)
        cores.latest.status = SyncLine.NoConnection
        runCurrent()
        assertThat(store.needsActionCount.value).isEqualTo(1)

        store.refresh(AgentsResource.Spaces)
        runCurrent()
        store.onSessionEnded()
        assertThat(spaces.value).isEqualTo(AgentsRead.Loading)
        assertThat(store.read(AgentsResource.NeedsAction).value).isEqualTo(AgentsRead.Loading)
        assertThat(store.needsActionCount.value).isNull()
        assertThat(store.syncLine.value).isNull()
        assertThat(ownership(store, own)).isEqualTo(AgentOwnership.Unknown(isReading = true))

        // Nothing that is still there for a moment reads, and no answer comes in.
        val before = calls.size
        shown.close()
        store.show(AgentsResource.Spaces)
        store.refresh(AgentsResource.Spaces)
        cores.latest.markEverythingStale()
        store.agentEdited(checkNotNull(aDetailResponse().toDetail()))
        store.reread(AgentsResource.Spaces)
        assertThat(store.loadMore(AgentsResource.HubActivity)).isEqualTo(AgentsResult.Success(Unit))
        advanceTimeBy(60.seconds)
        assertThat(calls.size - before).isAtMost(0)
        assertThat(spaces.value).isEqualTo(AgentsRead.Loading)
    }

    @Test
    fun `screens made anew begin with nothing`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Spaces)
        settle()
        store.onSessionEnded()
        store.onSessionStarted()
        assertThat(store.read(AgentsResource.Spaces).value).isEqualTo(AgentsRead.Loading)
        assertThat(store.read(AgentsResource.Spaces).value.valueOrNull()).isNull()

        // What was shown before isn't any more.
        cores.latest.markEverythingStale()
        settle()
        assertThat(calls.count { it == "directory" }).isEqualTo(1)
        store.show(AgentsResource.Spaces)
        settle()
        assertThat(calls.count { it == "directory" }).isEqualTo(2)
        assertThat(spaces(store).cards).hasSize(1)
    }

    @Test
    fun `an answer of before does not come into the screens made anew`() = runTest {
        val store = createStore()
        store.show(AgentsResource.Spaces)
        runCurrent()
        store.onSessionEnded()
        store.onSessionStarted()
        store.show(AgentsResource.NeedsAction)
        settle()
        assertThat(store.read(AgentsResource.Spaces).value).isEqualTo(AgentsRead.Loading)
    }

    @Test
    fun `a sign-out drops everything`() = runTest {
        val sessionScope = backgroundScope + Job(backgroundScope.coroutineContext[Job])
        val store = createStore(sessionScope)
        store.show(AgentsResource.Spaces)
        settle()
        assertThat(store.read(AgentsResource.Spaces).value).isInstanceOf(AgentsRead.Loaded::class.java)
        sessionScope.cancel()
        runCurrent()
        assertThat(store.read(AgentsResource.Spaces).value).isEqualTo(AgentsRead.Loading)
        assertThat(ownership(store, own)).isEqualTo(AgentOwnership.Unknown(isReading = true))
    }

    private suspend fun ownership(store: DefaultAgentsStore, userId: UserId) = store.ownership(userId).first()

    private fun spaces(store: DefaultAgentsStore) = checkNotNull(store.read(AgentsResource.Spaces).value.valueOrNull())

    private val repairedDm = RoomId("!repaired:spiral.md")

    private fun isOwnerDmReachable(store: DefaultAgentsStore) = store.read(AgentsResource.Agent(agentId)).value.valueOrNull()?.detail?.isOwnerDmReachable

    private fun agentName(store: DefaultAgentsStore) = store.read(AgentsResource.Agent(agentId)).value.valueOrNull()?.detail?.displayName

    private fun visitors(store: DefaultAgentsStore) = store.read(AgentsResource.NeedsAction).value.valueOrNull()?.visitors?.map { it.id }

    /** Long enough for every request of a read, and shorter than any retry. */
    private fun TestScope.settle() {
        advanceTimeBy(50.milliseconds)
        runCurrent()
    }

    /** After [settle]: the read failed at 1 ms, and the retry's request is out, not answered. */
    private fun TestScope.startFirstRetry() {
        advanceTimeBy(2_001.milliseconds - 50.milliseconds)
        runCurrent()
    }

    private fun TestScope.createStore(
        sessionScope: CoroutineScope = backgroundScope,
        client: AgentPlatformClient = aClient(),
        unconfined: Boolean = false,
        coreFactory: AgentsCoreFactory = cores,
    ) = DefaultAgentsStore(
        // The delivery's dispatcher is the test's, set before the store's first step
        sessionCoroutineScope = sessionScope.also { delivery.dispatcher = StandardTestDispatcher(testScheduler) },
        dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = unconfined),
        reader = AgentsReader(client, FakeRoomToolsRules(), FakeOwnAgents(), testCoroutineDispatchers()),
        coreFactory = coreFactory,
    )

    private fun aClient() = FakeAgentPlatformClient(
        agentSpaces = FakeAgentSpacesApi(
            listMyAgentSpacesResult = {
                calls += "directory"
                directory
            },
            fetchMyAgentSpaceResult = {
                calls += "space $it"
                spaceDetail(it)
            },
            fetchAgentReadModelResult = {
                calls += "agent $it"
                readModel()
            },
            fetchAgentRoomViewResult = { rooms },
        ),
        agents = FakeAgentsApi(
            listAgentActivityResult = { _, state, limit, cursor ->
                calls += "activity $state $limit $cursor"
                activity(limit, cursor)
            },
            listAgentBlocksResult = { _, limit, cursor ->
                calls += "blocks $limit $cursor"
                blocks(limit, cursor)
            },
        ),
        notifications = FakeNotificationsApi(
            getNotificationsResult = { limit, cursor ->
                calls += "notifications $limit $cursor"
                notifications(limit, cursor)
            },
        ),
    )
}
