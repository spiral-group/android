/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.room.joined

import android.app.Activity
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.Lifecycle
import com.bumble.appyx.core.children.ChildEntry
import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.ParentNode
import com.bumble.appyx.core.node.node
import com.bumble.appyx.core.state.SavedStateMap
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.appnav.di.RoomGraphFactory
import io.element.android.appnav.room.RoomFlowNode
import io.element.android.appnav.room.RoomNavigationTarget
import io.element.android.features.forward.test.FakeForwardEntryPoint
import io.element.android.features.joinroom.api.JoinRoomEntryPoint
import io.element.android.features.messages.api.MessagesEntryPoint
import io.element.android.features.roomaliasresolver.api.RoomAliasResolverEntryPoint
import io.element.android.features.roomdetails.api.RoomDetailsEntryPoint
import io.element.android.features.space.api.SpaceEntryPoint
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.childNode
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.RoomIdOrAlias
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMembershipObserver
import io.element.android.libraries.matrix.api.room.alias.ResolvedRoomAlias
import io.element.android.libraries.matrix.test.A_ROOM_ALIAS
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.FakeRoomLeaveWork
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.ui.room.LoadingRoomStateFlowFactory
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.services.appnavstate.impl.DefaultActiveRoomsHolder
import io.element.android.services.appnavstate.test.FakeAppNavigationStateService
import io.element.android.tests.testutils.node.FakeNodeFactoriesBindings
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import java.util.Optional

/**
 * A configuration change Android doesn't hand to the app (a font scale) recreates the activity, and the chat's flow comes back
 * from its saved state (the a11y sweep's finding, 2026-12-04): it has to come back on the screen the person was on. The room it was
 * on is held under the flow's id, so a restored flow takes back exactly its own room, and a room no flow holds any more is gone.
 */
class JoinedRoomFlowNodeRestoreTest : RobolectricTest() {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val holder = DefaultActiveRoomsHolder()
    private val graphRooms = mutableListOf<JoinedRoom>()
    private val leaveWork = FakeRoomLeaveWork()

    @Test
    fun `restored after a recreation, the chat's flow is still on room details, on the room it held`() = runTest {
        val room = aRoom()
        val before = createJoinedRoomFlowNode(joinedRoom = room, client = LoadingClient(), savedState = null)
        before.parentNodeTestHelper()
        before.loadedFlow().backstack.push(JoinedRoomLoadedFlowNode.NavTarget.RoomDetails)
        assertThat(holder.getHeldRoom(before.id)).isSameInstanceAs(room)
        val savedState = before.saveInstanceState { true }

        // WHEN the activity goes through a configuration change: its state is saved, then the old tree is destroyed, and loading the
        // room again would take the client a while
        before.recreated()
        val after = createJoinedRoomFlowNode(joinedRoom = null, client = LoadingClient(), savedState = savedState)
        after.parentNodeTestHelper()

        // THEN the restored child is the loaded flow, on that very room, still on room details
        assertThat(after.backstack.activeElement).isEqualTo(JoinedRoomFlowNode.NavTarget.Loaded)
        val loadedAfter = after.childNode(JoinedRoomFlowNode.NavTarget.Loaded) as? JoinedRoomLoadedFlowNode
        assertThat(loadedAfter!!.backstack.activeElement).isEqualTo(JoinedRoomLoadedFlowNode.NavTarget.RoomDetails)
        assertThat(graphRooms.last()).isSameInstanceAs(room)
    }

    @Test
    fun `two flows of one room each get back their own room, and Back from both leaves nothing held`() = runTest {
        // The room opened by id, then by id again from «View in timeline» (pinned messages, room details), each on its own instance
        val first = aRoom()
        val second = aRoom()
        val bottom = createJoinedRoomFlowNode(joinedRoom = first, client = LoadingClient(), savedState = null).apply { parentNodeTestHelper() }
        val top = createJoinedRoomFlowNode(joinedRoom = second, client = LoadingClient(), savedState = null).apply { parentNodeTestHelper() }
        top.loadedFlow().backstack.push(JoinedRoomLoadedFlowNode.NavTarget.RoomDetails)
        val bottomState = bottom.saveInstanceState { true }
        val topState = top.saveInstanceState { true }
        bottom.recreated()
        top.recreated()

        // WHEN both are restored, the bottom first as Appyx does
        val bottomAfter = createJoinedRoomFlowNode(null, LoadingClient(), bottomState).apply { parentNodeTestHelper() }
        val topAfter = createJoinedRoomFlowNode(null, LoadingClient(), topState).apply { parentNodeTestHelper() }

        // THEN each is on its own room, and the visible one still on room details
        assertThat(holder.getHeldRoom(bottomAfter.id)).isSameInstanceAs(first)
        assertThat(holder.getHeldRoom(topAfter.id)).isSameInstanceAs(second)
        assertThat(topAfter.loadedFlow().backstack.activeElement).isEqualTo(JoinedRoomLoadedFlowNode.NavTarget.RoomDetails)
        // AND Back from both leaves no room held
        topAfter.updateLifecycleState(Lifecycle.State.DESTROYED)
        assertThat(holder.getHeldRoom(bottomAfter.id)).isSameInstanceAs(first)
        bottomAfter.updateLifecycleState(Lifecycle.State.DESTROYED)
        assertThat(holder.getActiveRoom(A_SESSION_ID)).isNull()
        assertThat(leaveWork.destroyed).hasSize(2)
    }

    @Test
    fun `after a recreation, Back from a flow opened by alias leaves nothing held`() = runTest {
        val client = RoomsClient()
        val resolver = FakeRoomAliasResolverEntryPoint()
        val before = createRoomFlowNode(A_ROOM_ALIAS.toRoomIdOrAlias(), client, resolver, savedState = null).apply { parentNodeTestHelper() }
        resolver.resolve()
        runCurrent()
        before.loadedFlow().backstack.push(JoinedRoomLoadedFlowNode.NavTarget.RoomDetails)
        val savedState = before.saveInstanceState { true }

        // WHEN the activity is recreated: the restored flow resolves the alias again and loads the room again
        before.recreated()
        val after = createRoomFlowNode(A_ROOM_ALIAS.toRoomIdOrAlias(), client, resolver, savedState).apply { parentNodeTestHelper() }
        runCurrent()
        resolver.resolve()
        runCurrent()
        assertThat(client.made).hasSize(2)

        // AND the person goes Back
        after.updateLifecycleState(Lifecycle.State.DESTROYED)

        // THEN no room is held, the one from before the recreation included
        assertThat(holder.getActiveRoom(A_SESSION_ID)).isNull()
        assertThat(leaveWork.destroyed).hasSize(2)
    }

    @Test
    fun `after a recreation, a flow by id comes back on room details, and Back leaves nothing held`() = runTest {
        val client = RoomsClient()
        val before = createRoomFlowNode(A_ROOM_ID.toRoomIdOrAlias(), client, FakeRoomAliasResolverEntryPoint(), savedState = null)
            .apply { parentNodeTestHelper() }
        runCurrent()
        before.loadedFlow().backstack.push(JoinedRoomLoadedFlowNode.NavTarget.RoomDetails)
        val savedState = before.saveInstanceState { true }

        before.recreated()
        val after = createRoomFlowNode(A_ROOM_ID.toRoomIdOrAlias(), client, FakeRoomAliasResolverEntryPoint(), savedState)
            .apply { parentNodeTestHelper() }
        runCurrent()

        assertThat(after.loadedFlow().backstack.activeElement).isEqualTo(JoinedRoomLoadedFlowNode.NavTarget.RoomDetails)
        assertThat(client.made).hasSize(1)
        after.updateLifecycleState(Lifecycle.State.DESTROYED)
        assertThat(holder.getActiveRoom(A_SESSION_ID)).isNull()
    }

    @Test
    fun `Back on a restored flow ends its room, and a later restore of the same state never takes that room`() = runTest {
        val room = aRoom()
        val savedState = savedOnRoomDetails(room)
        val restored = createJoinedRoomFlowNode(null, LoadingClient(), savedState).apply { parentNodeTestHelper() }
        assertThat(graphRooms.last()).isSameInstanceAs(room)

        // WHEN the person goes Back: the flow is destroyed, no configuration change
        restored.updateLifecycleState(Lifecycle.State.DESTROYED)

        // THEN its room left the holder, and a flow restored later waits for the client's room, never the one that went
        assertThat(holder.getHeldRoom(restored.id)).isNull()
        val later = createJoinedRoomFlowNode(null, LoadingClient(), savedState).apply { parentNodeTestHelper() }
        assertThat(later.backstack.activeElement).isEqualTo(JoinedRoomFlowNode.NavTarget.Loading)
    }

    @Test
    fun `restored with nothing held, as after a process death, the flow waits for the client's room without a crash`() = runTest {
        val savedState = savedOnRoomDetails(aRoom())
        holder.clear(A_SESSION_ID)

        // WHEN a new process restores the flow: its holder is empty, and the client is still loading the room
        val after = createJoinedRoomFlowNode(joinedRoom = null, client = LoadingClient(), savedState = savedState)
        after.parentNodeTestHelper()

        // THEN it falls back to loading, as before the change, with no loaded flow built on a room it doesn't have
        assertThat(after.backstack.activeElement).isEqualTo(JoinedRoomFlowNode.NavTarget.Loading)
        // (the restored Loaded element is on its way out, drawn by a loading node until then)
        assertThat(after.childNode(JoinedRoomFlowNode.NavTarget.Loaded)).isNotInstanceOf(JoinedRoomLoadedFlowNode::class.java)
    }

    @Test
    fun `a fresh open waits for the client's room and never takes one another flow holds`() = runTest {
        holder.addRoom("another flow", aRoom())
        val node = createJoinedRoomFlowNode(joinedRoom = null, client = LoadingClient(), savedState = null)
        node.parentNodeTestHelper()
        assertThat(node.backstack.activeElement).isEqualTo(JoinedRoomFlowNode.NavTarget.Loading)
    }

    private fun aRoom() = FakeJoinedRoom(baseRoom = FakeBaseRoom(updateMembersResult = {}))

    /** A flow opened fresh on [room] and moved to room details, as saved for a recreation, then gone through it. */
    private fun TestScope.savedOnRoomDetails(room: JoinedRoom): SavedStateMap {
        val before = createJoinedRoomFlowNode(joinedRoom = room, client = LoadingClient(), savedState = null)
        before.parentNodeTestHelper()
        before.loadedFlow().backstack.push(JoinedRoomLoadedFlowNode.NavTarget.RoomDetails)
        return before.saveInstanceState { true }.also { before.recreated() }
    }

    /** What a configuration change does to the old tree: every loaded flow sees its activity changing, then the tree is destroyed. */
    private fun Node.recreated() {
        loadedFlows().forEach {
            it.currentActivity = object : Activity() {
                override fun isChangingConfigurations() = true
            }
        }
        updateLifecycleState(Lifecycle.State.DESTROYED)
    }

    private fun Node.loadedFlow(): JoinedRoomLoadedFlowNode = loadedFlows().single()

    private fun Node.loadedFlows(): List<JoinedRoomLoadedFlowNode> {
        if (this is JoinedRoomLoadedFlowNode) return listOf(this)
        val children = (this as? ParentNode<*>)?.children?.value?.values.orEmpty()
        return children.mapNotNull { (it as? ChildEntry.Initialized<*>)?.node }.flatMap { it.loadedFlows() }
    }

    private fun TestScope.graph(client: MatrixClient, resolver: RoomAliasResolverEntryPoint) = FakeNodeFactoriesBindings(
        mapOf(
            RoomFlowNode::class to AssistedNodeFactory { buildContext, plugins ->
                RoomFlowNode(
                    buildContext = buildContext,
                    plugins = plugins,
                    client = client,
                    joinRoomEntryPoint = object : JoinRoomEntryPoint {
                        override fun createNode(parentNode: Node, buildContext: BuildContext, inputs: JoinRoomEntryPoint.Inputs): Node =
                            node(buildContext) {}
                    },
                    roomAliasResolverEntryPoint = resolver,
                    membershipObserver = RoomMembershipObserver(),
                    analyticsService = FakeAnalyticsService(),
                )
            },
            JoinedRoomFlowNode::class to AssistedNodeFactory { buildContext, plugins ->
                JoinedRoomFlowNode(
                    buildContext = buildContext,
                    plugins = plugins,
                    loadingRoomStateFlowFactory = LoadingRoomStateFlowFactory(client),
                    analyticsService = FakeAnalyticsService(),
                    activeRoomsHolder = holder,
                )
            },
            JoinedRoomLoadedFlowNode::class to AssistedNodeFactory { buildContext, plugins ->
                JoinedRoomLoadedFlowNode(
                    buildContext = buildContext,
                    plugins = plugins,
                    messagesEntryPoint = FakeMessagesEntryPoint(),
                    roomDetailsEntryPoint = FakeRoomDetailsEntryPoint(),
                    spaceEntryPoint = FakeSpaceEntryPoint(),
                    forwardEntryPoint = FakeForwardEntryPoint(),
                    appNavigationStateService = FakeAppNavigationStateService(),
                    sessionCoroutineScope = backgroundScope,
                    roomGraphFactory = object : RoomGraphFactory {
                        override fun create(room: JoinedRoom): Any = graphRooms.add(room)
                    },
                    matrixClient = FakeMatrixClient(),
                    activeRoomsHolder = holder,
                    analyticsService = FakeAnalyticsService(),
                    roomLeaveWork = leaveWork,
                )
            },
        )
    )

    private fun buildContext(client: MatrixClient, resolver: RoomAliasResolverEntryPoint, savedState: SavedStateMap?, scope: TestScope) =
        BuildContext(
            ancestryInfo = AncestryInfo.Child(anchor = FakeParentNode(graph = scope.graph(client, resolver))),
            savedStateMap = savedState,
            customisations = NodeCustomisationDirectoryImpl(),
        )

    private fun TestScope.createJoinedRoomFlowNode(joinedRoom: JoinedRoom?, client: MatrixClient, savedState: SavedStateMap?): JoinedRoomFlowNode {
        val inputs = JoinedRoomFlowNode.Inputs(roomId = A_ROOM_ID, joinedRoom = joinedRoom, initialElement = RoomNavigationTarget.Root())
        return JoinedRoomFlowNode(
            buildContext = buildContext(client, FakeRoomAliasResolverEntryPoint(), savedState, this),
            plugins = listOf(inputs, FakeJoinedRoomLoadedFlowNodeCallback()),
            loadingRoomStateFlowFactory = LoadingRoomStateFlowFactory(client),
            analyticsService = FakeAnalyticsService(),
            activeRoomsHolder = holder,
        )
    }

    private fun TestScope.createRoomFlowNode(
        roomIdOrAlias: RoomIdOrAlias,
        client: MatrixClient,
        resolver: RoomAliasResolverEntryPoint,
        savedState: SavedStateMap?,
    ): RoomFlowNode {
        val inputs = RoomFlowNode.Inputs(
            roomIdOrAlias = roomIdOrAlias,
            roomDescription = Optional.empty(),
            serverNames = emptyList(),
            trigger = Optional.empty(),
            initialElement = RoomNavigationTarget.Root(),
        )
        return RoomFlowNode(
            buildContext = buildContext(client, resolver, savedState, this),
            plugins = listOf(inputs, FakeJoinedRoomLoadedFlowNodeCallback()),
            client = client,
            joinRoomEntryPoint = object : JoinRoomEntryPoint {
                override fun createNode(parentNode: Node, buildContext: BuildContext, inputs: JoinRoomEntryPoint.Inputs): Node = node(buildContext) {}
            },
            roomAliasResolverEntryPoint = resolver,
            membershipObserver = RoomMembershipObserver(),
            analyticsService = FakeAnalyticsService(),
        )
    }

    /** A client still loading the room, as the real one is right after a recreation. */
    private class LoadingClient(
        private val client: FakeMatrixClient = FakeMatrixClient(),
    ) : MatrixClient by client {
        override suspend fun getJoinedRoom(roomId: RoomId): JoinedRoom? = CompletableDeferred<JoinedRoom?>().await()
    }

    /** A client of a joined room that hands out a new instance of it each time it is asked, as the real one does. */
    private class RoomsClient(
        private val client: FakeMatrixClient = FakeMatrixClient().apply {
            getRoomInfoFlowLambda = { MutableStateFlow(Optional.of(aRoomInfo(currentUserMembership = CurrentUserMembership.JOINED))) }
        },
    ) : MatrixClient by client {
        val made = mutableListOf<JoinedRoom>()

        override suspend fun getJoinedRoom(roomId: RoomId): JoinedRoom = FakeJoinedRoom(baseRoom = FakeBaseRoom(updateMembersResult = {}))
            .also { made += it }
    }

    /** The alias resolver's screen, which resolves when the test says so. */
    private class FakeRoomAliasResolverEntryPoint : RoomAliasResolverEntryPoint {
        private var callback: RoomAliasResolverEntryPoint.Callback? = null

        fun resolve() = callback!!.onAliasResolved(ResolvedRoomAlias(A_ROOM_ID, emptyList()))

        override fun createNode(
            parentNode: Node,
            buildContext: BuildContext,
            params: RoomAliasResolverEntryPoint.Params,
            callback: RoomAliasResolverEntryPoint.Callback,
        ): Node = node(buildContext) {}.also { this.callback = callback }
    }

    private class FakeMessagesEntryPoint : MessagesEntryPoint {
        override fun createNode(
            parentNode: Node,
            buildContext: BuildContext,
            params: MessagesEntryPoint.Params,
            callback: MessagesEntryPoint.Callback,
        ): Node = node(buildContext) {}
    }

    private class FakeRoomDetailsEntryPoint : RoomDetailsEntryPoint {
        override fun createNode(
            parentNode: Node,
            buildContext: BuildContext,
            params: RoomDetailsEntryPoint.Params,
            callback: RoomDetailsEntryPoint.Callback,
        ): Node = node(buildContext) {}
    }

    private class FakeSpaceEntryPoint : SpaceEntryPoint {
        override fun createNode(
            parentNode: Node,
            buildContext: BuildContext,
            inputs: SpaceEntryPoint.Inputs,
            callback: SpaceEntryPoint.Callback,
        ): Node = node(buildContext) {}
    }
}
