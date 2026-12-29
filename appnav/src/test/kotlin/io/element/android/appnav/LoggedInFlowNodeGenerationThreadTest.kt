/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.appnav

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.appnav.room.RoomNavigationTarget
import io.element.android.appnav.spiral.publishedPostLanding
import io.element.android.features.ftue.api.state.FtueState
import io.element.android.features.ftue.test.FakeFtueService
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.test.FakeHomeTabSelector
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** An interactive post's generation thread on the session's stack (I6 § 2.2 step 7, § 2.6.8): one unit with the chat it was opened from. */
class LoggedInFlowNodeGenerationThreadTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private var fixture: LoggedInFlowNodeFixture? = null
    private val dm = RoomId("!dm:server.org")
    private val group = RoomId("!group:server.org")
    private val thread = ThreadId("\$root")
    private val post = EventId("\$post")

    @Test
    fun `a thread opened from its own DM goes inside the DM's screen, so Back returns to the DM and not to Chats`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(room(dm))
        val dmKey = node.backstack.elements.value.last().key

        fixture!!.homeCallback!!.openRoute(HomeRoute.Thread(dm, thread, overRoomId = dm))
        runCurrent()

        // The DM's screen stays, the thread pushed in it (by RoomFlowNode.attachThread): no DM in place of it, the thread alone
        assertThat(node.live().map { it.key }).containsExactly(node.homeKey(), dmKey).inOrder()
    }

    @Test
    fun `a thread opened from another chat is the DM's screen over that chat`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(room(group))

        fixture!!.homeCallback!!.openRoute(HomeRoute.Thread(dm, thread, overRoomId = group))
        runCurrent()

        assertThat(node.rooms()).containsExactly(
            group to RoomNavigationTarget.Root(),
            dm to RoomNavigationTarget.Root(threadId = thread),
        ).inOrder()
    }

    @Test
    fun `an agent DM's invite opens over the chat the start came from, so Back returns to it and not to Chats`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(room(group))

        fixture!!.homeCallback!!.openRoute(HomeRoute.AgentInvite(dm))
        runCurrent()

        assertThat(node.rooms()).containsExactly(group to RoomNavigationTarget.Root(), dm to RoomNavigationTarget.Root()).inOrder()
    }

    // D11: a post's start held while the agent's DM was an invite opens its thread once the person accepted the DM on its page, the DM's
    // screen on top of the chat the start came from
    @Test
    fun `a thread opened while its DM is on top, over the chat the start came from, takes the DM's place, and its post lands on that chat`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(room(group))
        node.backstack.push(room(dm))

        fixture!!.homeCallback!!.openRoute(HomeRoute.Thread(dm, thread, overRoomId = group))
        runCurrent()

        assertThat(node.rooms()).containsExactly(
            group to RoomNavigationTarget.Root(),
            dm to RoomNavigationTarget.Root(threadId = thread),
        ).inOrder()

        fixture!!.homeCallback!!.openRoute(HomeRoute.PublishedPost(threadRoomId = dm, roomId = group, postId = post))
        runCurrent()

        assertThat(node.rooms()).containsExactly(group to RoomNavigationTarget.Root(eventId = post))
    }

    @Test
    fun `a post sent into the chat a thread was opened over puts that chat on the post in place of both, coming in from behind`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(room(group))
        node.backstack.push(room(dm, RoomNavigationTarget.Root(threadId = thread)))

        fixture!!.homeCallback!!.openRoute(HomeRoute.PublishedPost(threadRoomId = dm, roomId = group, postId = post))
        runCurrent()

        assertThat(node.rooms()).containsExactly(group to RoomNavigationTarget.Root(eventId = post))
        assertThat(node.live().first().key.navTarget).isEqualTo(LoggedInFlowNode.NavTarget.Home)
        // As on Back: the chat comes from behind, the thread's screen leaves
        val landing = node.backstack.elements.value.single { (it.key.navTarget as? LoggedInFlowNode.NavTarget.Room)?.roomIdOrAlias == group.toRoomIdOrAlias() }
        assertThat(landing.fromState).isEqualTo(BackStack.State.STASHED)
        assertThat(node.backstack.elements.value.last().targetState).isEqualTo(BackStack.State.DESTROYED)
    }

    @Test
    fun `a post sent into the DM a thread was opened inside puts the DM on the post, not Chats`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(room(dm))
        val dmKey = node.backstack.elements.value.last().key

        fixture!!.homeCallback!!.openRoute(HomeRoute.PublishedPost(threadRoomId = dm, roomId = dm, postId = post))
        runCurrent()

        assertThat(node.rooms()).containsExactly(dm to RoomNavigationTarget.Root(eventId = post))
        assertThat(node.live().last().key).isNotEqualTo(dmKey)
    }

    @Test
    fun `a post sent once the person left the thread moves nothing`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(room(group))
        val stack = node.live()

        fixture!!.homeCallback!!.openRoute(HomeRoute.PublishedPost(threadRoomId = dm, roomId = group, postId = post))
        runCurrent()

        assertThat(node.live()).isEqualTo(stack)
    }

    @Test
    fun `the landing hands over the chat's joined room, so its screen doesn't load the room again`() = runTest {
        val joinedRoom = FakeJoinedRoom()
        val client = FakeMatrixClient().apply { givenGetRoomResult(group, joinedRoom) }

        val landing = publishedPostLanding(HomeRoute.PublishedPost(threadRoomId = dm, roomId = group, postId = post), client)

        assertThat(landing.roomIdOrAlias).isEqualTo(group.toRoomIdOrAlias())
        assertThat(landing.initialElement).isEqualTo(RoomNavigationTarget.Root(eventId = post, joinedRoom = joinedRoom))
    }

    @Test
    fun `a landing that no longer applies gives the room it read back`() = runTest {
        val node = createNodeAtHome()
        val baseRoom = FakeBaseRoom()
        fixture!!.client.givenGetRoomResult(group, FakeJoinedRoom(baseRoom = baseRoom))
        node.backstack.push(room(group))

        fixture!!.homeCallback!!.openRoute(HomeRoute.PublishedPost(threadRoomId = dm, roomId = group, postId = post))
        runCurrent()

        baseRoom.assertDestroyed()
    }

    private fun room(roomId: RoomId, initialElement: RoomNavigationTarget = RoomNavigationTarget.Root()) =
        LoggedInFlowNode.NavTarget.Room(roomIdOrAlias = roomId.toRoomIdOrAlias(), initialElement = initialElement)

    private fun LoggedInFlowNode.live() = backstack.elements.value.filter { it.targetState != BackStack.State.DESTROYED }

    private fun LoggedInFlowNode.rooms() = live().mapNotNull { element ->
        (element.key.navTarget as? LoggedInFlowNode.NavTarget.Room)?.let { RoomId(it.roomIdOrAlias.identifier) to it.initialElement }
    }

    private fun LoggedInFlowNode.homeKey() = backstack.elements.value.first { it.key.navTarget == LoggedInFlowNode.NavTarget.Home }.key

    private fun TestScope.createNodeAtHome(): LoggedInFlowNode =
        LoggedInFlowNodeFixture(this, FakeHomeTabSelector(showRootResult = { _, _ -> }), FakeFtueService().apply { state.value = FtueState.Complete })
            .also { fixture = it }
            .createNode()
            .apply { parentNodeTestHelper() }
}
