/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.appnav

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.core.node.node
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.appnav.room.RoomNavigationTarget
import io.element.android.features.agents.api.AgentsInitialTarget
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.ftue.api.state.FtueState
import io.element.android.features.ftue.test.FakeFtueService
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.hometabs.test.FakeHomeTabSelector
import io.element.android.features.preferences.api.PreferencesEntryPoint.InitialTarget
import io.element.android.features.securebackup.api.SecureBackupEntryPoint
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.spiralpush.api.SpiralTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** The routes into the tabs, of Home itself and from outside. */
class LoggedInFlowNodeRoutesTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private var fixture: LoggedInFlowNodeFixture? = null
    private val rootRequests = mutableListOf<Pair<HomeTab, Boolean>>()
    private val selector = FakeHomeTabSelector(showRootResult = { tab, isSearchOpen -> rootRequests += tab to isSearchOpen })

    @Test
    fun `what a tab asks for goes over Home`() = runTest {
        val node = createNodeAtHome()
        fixture!!.homeCallback!!.openRoute(HomeRoute.StartChat)
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.CreateRoom).inOrder()
        fixture!!.homeCallback!!.openRoute(HomeRoute.Settings(SettingsTarget.About))
        assertThat(node.backstack.activeElement).isEqualTo(LoggedInFlowNode.NavTarget.Settings(InitialTarget.About))
        fixture!!.homeCallback!!.openRoute(HomeRoute.ResetEncryption)
        assertThat(node.backstack.activeElement)
            .isEqualTo(LoggedInFlowNode.NavTarget.SecureBackup(SecureBackupEntryPoint.InitialTarget.ResetIdentity))
    }

    @Test
    fun `the Agents tab's screens go over Home, and a chat opened from them over them`() = runTest {
        selector.selected.value = HomeTab.Agents
        val node = createNodeAtHome()
        val target = AgentsInitialTarget.Agent(AN_AGENT_ID)
        fixture!!.homeCallback!!.openRoute(HomeRoute.Agents(target))
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Agents(target)).inOrder()
        assertThat(fixture!!.agentsEntryPoint.targets).containsExactly(target)
        fixture!!.agentsEntryPoint.callback!!.openRoom(A_ROOM_ID)
        runCurrent()
        assertThat(node.stack()).hasSize(3)
        assertThat(node.stack()[1]).isEqualTo(LoggedInFlowNode.NavTarget.Agents(target))
        assertThat(node.stack().last()).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
        // Back returns to the Agents tab, not to Chats
        assertThat(selector.selected.value).isEqualTo(HomeTab.Agents)
        assertThat(rootRequests).isEmpty()
    }

    @Test
    fun `a feed page opens another over it, a chat over that, and Back walks them back to Latest`() = runTest {
        selector.selected.value = HomeTab.Feed
        val node = createNodeAtHome()
        val post = FeedTarget.Post("p1")
        val author = FeedTarget.Author("@bob:spiral.md")
        fixture!!.homeCallback!!.openRoute(HomeRoute.Feed(post))
        fixture!!.feedEntryPoint.callbacks.getValue(post).open(author)
        assertThat(node.stack()).containsExactly(
            LoggedInFlowNode.NavTarget.Home,
            LoggedInFlowNode.NavTarget.Feed(post),
            LoggedInFlowNode.NavTarget.Feed(author),
        ).inOrder()
        fixture!!.feedEntryPoint.callbacks.getValue(author).openRoom(A_ROOM_ID)
        runCurrent()
        assertThat(node.stack().last()).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
        node.backstack.pop()
        node.backstack.pop()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(post)).inOrder()
        fixture!!.feedEntryPoint.callbacks.getValue(post).close()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        // Back returns to the Feed tab, not to Chats
        assertThat(selector.selected.value).isEqualTo(HomeTab.Feed)
        assertThat(rootRequests).isEmpty()
    }

    @Test
    fun `a feed page on top isn't pushed again, and one this build hasn't isn't pushed at all`() = runTest {
        val node = createNodeAtHome(feedCanOpen = { it != FeedTarget.Activity })
        val post = FeedTarget.Post("p1")
        repeat(2) { fixture!!.homeCallback!!.openRoute(HomeRoute.Feed(post)) }
        fixture!!.feedEntryPoint.callbacks.getValue(post).open(post)
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(post)).inOrder()
        fixture!!.feedEntryPoint.callbacks.getValue(post).open(FeedTarget.Activity)
        assertThat(node.stack().last()).isEqualTo(LoggedInFlowNode.NavTarget.Feed(post))
    }

    // W12 § 9: the feed has no room, so a person or room link in a post opens as from outside (W2 § 5.1)

    @Test
    fun `a person's link in a post opens their profile over Chats in place of the feed's pages, and Back lands on Home`() = runTest {
        val node = createNodeAtHome()
        val post = FeedTarget.Post("p1")
        fixture!!.homeCallback!!.openRoute(HomeRoute.Feed(post))
        fixture!!.feedEntryPoint.callbacks.getValue(post).open(FeedTarget.Author("@bob:spiral.md"))
        fixture!!.feedEntryPoint.callbacks.getValue(post).openLink(PermalinkData.UserLink(A_USER_ID_2))
        runCurrent()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(A_USER_ID_2)).inOrder()
        assertThat(rootRequests.last()).isEqualTo(HomeTab.Chats to false)
        node.backstack.pop()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        rootRequests.clear()
        // From Latest, the same
        fixture!!.homeCallback!!.openRoute(HomeRoute.Link(PermalinkData.UserLink(A_USER_ID_2)))
        runCurrent()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(A_USER_ID_2)).inOrder()
        assertThat(rootRequests).containsExactly(HomeTab.Chats to false)
    }

    @Test
    fun `a person's link in a post opened over a chat clears only the feed's pages, and Back returns to the chat`() = runTest {
        val node = createNodeAtHome()
        // A page that isn't the feed's, as a chat is
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        node.pushFeedPost("p1")
        fixture!!.feedEntryPoint.callbacks.getValue(FeedTarget.Post("p1")).openLink(PermalinkData.UserLink(A_USER_ID_2))
        runCurrent()
        assertThat(node.stack()).containsExactly(
            LoggedInFlowNode.NavTarget.Home,
            LoggedInFlowNode.NavTarget.CreateRoom,
            LoggedInFlowNode.NavTarget.UserProfile(A_USER_ID_2),
        ).inOrder()
        node.backstack.pop()
        assertThat(node.stack().last()).isEqualTo(LoggedInFlowNode.NavTarget.CreateRoom)
    }

    // W12 § 6: a post is one page whatever comment it was opened at

    @Test
    fun `a post opened at a comment is the post on top for a link to it, from outside or inside`() = runTest {
        val node = createNodeAtHome()
        fixture!!.homeCallback!!.openRoute(HomeRoute.Feed(FeedTarget.Activity))
        fixture!!.feedEntryPoint.callbacks.getValue(FeedTarget.Activity).open(FeedTarget.Post("p1", commentId = "c1"))
        val postKey = node.backstack.elements.value.last().key
        val stack = node.stack()
        // From outside: the post on top stays as it is, with what was typed
        node.openFeedPost("p1")
        assertThat(node.backstack.elements.value.last { it.targetState != BackStack.State.DESTROYED }.key).isSameInstanceAs(postKey)
        assertThat(node.stack()).isEqualTo(stack)
        // From inside it: no second post
        node.pushFeedPost("p1")
        assertThat(node.stack()).isEqualTo(stack)
    }

    // A push of the element on top is no push (Appyx), and the feed's pages go first: a double tap opens one profile
    @Test
    fun `a second tap on the same person's link pushes no second profile`() = runTest {
        val node = createNodeAtHome()
        repeat(2) { fixture!!.homeCallback!!.openRoute(HomeRoute.Link(PermalinkData.UserLink(A_USER_ID_2))) }
        runCurrent()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(A_USER_ID_2)).inOrder()
    }

    // Inside the screen's transition the post's page still shows, so a second tap on the link comes from it while the profile is pushed
    @Test
    fun `two taps on a person's link in a post, the second inside the transition, make one profile page`() = runTest {
        val node = createNodeAtHome()
        val post = FeedTarget.Post("p1")
        fixture!!.homeCallback!!.openRoute(HomeRoute.Feed(post))
        val callback = fixture!!.feedEntryPoint.callbacks.getValue(post)
        // Both before the first is pushed
        repeat(2) { callback.openLink(PermalinkData.UserLink(A_USER_ID_2)) }
        runCurrent()
        // And one more once it is on top, its transition not finished
        callback.openLink(PermalinkData.UserLink(A_USER_ID_2))
        runCurrent()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(A_USER_ID_2)).inOrder()
        assertThat(fixture!!.profileNodes).containsExactly(A_USER_ID_2)
    }

    @Test
    fun `All notices from a post opened from the notices goes back to them, and pushes no second one`() = runTest {
        val node = createNodeAtHome()
        val post = FeedTarget.Post("p1")
        fixture!!.homeCallback!!.openRoute(HomeRoute.Feed(FeedTarget.Activity))
        fixture!!.feedEntryPoint.callbacks.getValue(FeedTarget.Activity).open(FeedTarget.Notices)
        fixture!!.feedEntryPoint.callbacks.getValue(FeedTarget.Notices).open(post)
        val noticesKey = node.backstack.elements.value.single { it.key.navTarget == LoggedInFlowNode.NavTarget.Feed(FeedTarget.Notices) }.key
        fixture!!.feedEntryPoint.callbacks.getValue(post).open(FeedTarget.Notices)
        assertThat(node.stack()).containsExactly(
            LoggedInFlowNode.NavTarget.Home,
            LoggedInFlowNode.NavTarget.Feed(FeedTarget.Activity),
            LoggedInFlowNode.NavTarget.Feed(FeedTarget.Notices),
        ).inOrder()
        assertThat(node.backstack.elements.value.last { it.targetState != BackStack.State.DESTROYED }.key).isSameInstanceAs(noticesKey)
    }

    @Test
    fun `a room's link in a post replaces the room stack, over Chats`() = runTest {
        val node = createNodeAtHome()
        val post = FeedTarget.Post("p1")
        fixture!!.homeCallback!!.openRoute(HomeRoute.Feed(post))
        val link = PermalinkData.RoomLink(roomIdOrAlias = A_ROOM_ID.toRoomIdOrAlias(), eventId = AN_EVENT_ID)
        fixture!!.feedEntryPoint.callbacks.getValue(post).openLink(link)
        runCurrent()
        val room = node.stack().last() as LoggedInFlowNode.NavTarget.Room
        assertThat(room.roomIdOrAlias).isEqualTo(A_ROOM_ID.toRoomIdOrAlias())
        assertThat(room.initialElement).isEqualTo(RoomNavigationTarget.Root(eventId = AN_EVENT_ID))
        assertThat(rootRequests.last()).isEqualTo(HomeTab.Chats to false)
    }

    @Test
    fun `a page closes itself, also under a page pushed over it, which stays`() = runTest {
        val node = createNodeAtHome()
        val post = FeedTarget.Post("p1")
        val author = FeedTarget.Author("@bob:spiral.md")
        fixture!!.homeCallback!!.openRoute(HomeRoute.Feed(post))
        fixture!!.feedEntryPoint.callbacks.getValue(post).open(author)
        val authorKey = node.backstack.elements.value.last().key
        // The post's delete answers now: only the post goes
        fixture!!.feedEntryPoint.callbacks.getValue(post).close()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(author)).inOrder()
        assertThat(node.backstack.elements.value.last().key).isSameInstanceAs(authorKey)
        // A second answer of a page that is gone takes nothing
        fixture!!.feedEntryPoint.callbacks.getValue(post).close()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(author)).inOrder()
    }

    @Test
    fun `a link from outside to the post on top leaves it as it is, and to another clears to Latest first`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        node.openFeedPost("p1")
        val postKey = node.backstack.elements.value.last().key
        node.openFeedPost("p1")
        // The same page, not a new one: what the person typed there stays
        assertThat(node.backstack.elements.value.last().key).isSameInstanceAs(postKey)
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post("p1"))).inOrder()
        node.openFeedPost("p2")
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post("p2"))).inOrder()
    }

    @Test
    fun `a link tapped inside the app opens the post over the person's page, and nothing when it is on top`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        node.pushFeedPost("p1")
        val postKey = node.backstack.elements.value.last().key
        node.pushFeedPost("p1")
        assertThat(node.stack()).containsExactly(
            LoggedInFlowNode.NavTarget.Home,
            LoggedInFlowNode.NavTarget.CreateRoom,
            LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post("p1")),
        ).inOrder()
        assertThat(node.backstack.elements.value.last().key).isSameInstanceAs(postKey)
    }

    @Test
    fun `a direct notification's tap opens what it is about, over its tab`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)

        // An approval over the Agents tab, the hub under the card (W5 § 7); ids as the app keeps them
        node.openSpiralTarget(SpiralTarget.Approval("A1"))
        val approval = AgentsInitialTarget.Approval(ApprovalId.of("a1"), viaHub = true)
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Agents(approval)).inOrder()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Agents)

        node.openSpiralTarget(SpiralTarget.Post("p1"))
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post("p1"))).inOrder()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Feed)

        // The notices and the activity over Latest, so that Back lands there (A21 F4)
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        node.openSpiralTarget(SpiralTarget.Notices)
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(FeedTarget.Notices)).inOrder()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Feed)
        val noticesKey = node.backstack.elements.value.last().key
        node.openSpiralTarget(SpiralTarget.Notices)
        // A second tap leaves the open page as it is
        assertThat(node.backstack.elements.value.last { it.targetState != BackStack.State.DESTROYED }.key).isSameInstanceAs(noticesKey)
        node.openSpiralTarget(SpiralTarget.Activity)
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(FeedTarget.Activity)).inOrder()
        node.backstack.pop()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Feed)

        // No target: the app as it was
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        node.openSpiralTarget(null)
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.CreateRoom).inOrder()
    }

    @Test
    fun `an agent's page and its limit, opened from the call, go over the page the person left, once`() = runTest {
        selector.selected.value = HomeTab.Chats
        val node = createNodeAtHome()
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        val limit = LoggedInFlowNode.NavTarget.Agents(AgentsInitialTarget.Usage(AN_AGENT_ID))
        repeat(2) { node.openSpiralTarget(SpiralTarget.AgentLimit(AN_AGENT_ID.value)) }
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.CreateRoom, limit).inOrder()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        node.openSpiralTarget(SpiralTarget.Agent(AN_AGENT_ID.value))
        assertThat(node.backstack.activeElement).isEqualTo(LoggedInFlowNode.NavTarget.Agents(AgentsInitialTarget.Agent(AN_AGENT_ID)))
        node.backstack.pop()
        node.backstack.pop()
        assertThat(node.backstack.activeElement).isEqualTo(LoggedInFlowNode.NavTarget.CreateRoom)
    }

    @Test
    fun `Home's settings are its tab`() = runTest {
        val node = createNodeAtHome()
        fixture!!.homeCallback!!.navigateToSettings()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    @Test
    fun `a call's chat opens at the call, over the tab it was asked from, which Back returns to`() = runTest {
        val node = createNodeAtHome()
        selector.select(HomeTab.Calls)
        fixture!!.homeCallback!!.openRoute(HomeRoute.Chat(A_ROOM_ID, AN_EVENT_ID))
        runCurrent()
        assertThat(node.stack().first()).isEqualTo(LoggedInFlowNode.NavTarget.Home)
        val room = node.stack().drop(1).single() as LoggedInFlowNode.NavTarget.Room
        assertThat(room.roomIdOrAlias).isEqualTo(A_ROOM_ID.toRoomIdOrAlias())
        assertThat(room.initialElement).isEqualTo(RoomNavigationTarget.Root(eventId = AN_EVENT_ID))
        assertThat(selector.selected.value).isEqualTo(HomeTab.Calls)
        assertThat(rootRequests).isEmpty()
    }

    @Test
    fun `a route to a tab pops to Home, closes the search and selects`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        node.backstack.push(LoggedInFlowNode.NavTarget.Settings())
        val home = node.homeKey()
        node.openTab(HomeTab.Agents)
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(node.backstack.activeElement).isEqualTo(LoggedInFlowNode.NavTarget.Home)
        // The same Home: a new one would lose its state
        assertThat(node.homeKey()).isEqualTo(home)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Agents)
        assertThat(rootRequests).containsExactly(HomeTab.Agents to false)
    }

    @Test
    fun `a route to a tab waits for Home`() = runTest {
        val ftueService = FakeFtueService()
        val node = createNode(ftueService)
        node.parentNodeTestHelper()
        var isOpened = false
        val job = backgroundScope.launch {
            node.openTab(HomeTab.Settings)
            isOpened = true
        }
        runCurrent()
        assertThat(isOpened).isFalse()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        ftueService.emitState(FtueState.Complete)
        runCurrent()
        job.join()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
    }

    @Test
    fun `a route to a page of the settings is over their root, over nothing else`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        node.openSettings(SettingsTarget.Privacy)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
        assertThat(node.stack()).containsExactly(
            LoggedInFlowNode.NavTarget.Home,
            LoggedInFlowNode.NavTarget.Settings(InitialTarget.ModerationAndSafety),
        ).inOrder()
    }

    @Test
    fun `the route to the search is Chats with the search open, without closing it first, and the next route closes it`() = runTest {
        selector.selected.value = HomeTab.Settings
        val node = createNodeAtHome()
        node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        node.openSearch()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        assertThat(rootRequests).containsExactly(HomeTab.Chats to true)
        node.openTab(HomeTab.Settings)
        assertThat(rootRequests.last()).isEqualTo(HomeTab.Settings to false)
    }

    @Test
    fun `a link or a notification to a room selects Chats`() = runTest {
        selector.selected.value = HomeTab.Settings
        val node = createNodeAtHome()
        node.attachRoom(roomIdOrAlias = A_ROOM_ID.toRoomIdOrAlias(), clearBackstack = true)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        assertThat(rootRequests).containsExactly(HomeTab.Chats to false)
        assertThat(node.stack().last()).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
    }

    @Test
    fun `a notification to a room keeps a recovery key being set up under it, and nothing else`() = runTest {
        for (keySetup in listOf(LoggedInFlowNode.NavTarget.SecureBackup(), LoggedInFlowNode.NavTarget.SetUpRecovery)) {
            val node = createNodeAtHome()
            node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
            node.backstack.push(keySetup)
            node.attachRoom(roomIdOrAlias = A_ROOM_ID.toRoomIdOrAlias(), clearBackstack = true)
            assertThat(node.stack().dropLast(1)).containsExactly(LoggedInFlowNode.NavTarget.Home, keySetup).inOrder()
            assertThat(node.stack().last()).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
            node.backstack.pop()
            assertThat(node.backstack.activeElement).isEqualTo(keySetup)
        }
    }

    @Test
    fun `a route to a tab from outside leaves a recovery key being set up on the screen, and nothing else over Home`() = runTest {
        val node = createNodeAtHome()
        for (keySetup in listOf(LoggedInFlowNode.NavTarget.SecureBackup(), LoggedInFlowNode.NavTarget.SetUpRecovery)) {
            node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
            node.backstack.push(keySetup)
            node.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
            node.openTab(HomeTab.Agents)
            assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, keySetup).inOrder()
            assertThat(node.backstack.activeElement).isEqualTo(keySetup)
            node.backstack.pop()
        }
        assertThat(rootRequests).containsExactly(HomeTab.Agents to false, HomeTab.Agents to false)
    }

    @Test
    fun `an identity reset that ends under a chat leaves the chat`() = runTest {
        val node = createNodeAtHome()
        node.backstack.push(LoggedInFlowNode.NavTarget.SecureBackup(SecureBackupEntryPoint.InitialTarget.ResetIdentity))
        runCurrent()
        val done = fixture!!.secureBackupCallback!!
        node.attachRoom(roomIdOrAlias = A_ROOM_ID.toRoomIdOrAlias(), clearBackstack = true)
        done.onDone()
        assertThat(node.stack()).hasSize(2)
        assertThat(node.stack().first()).isEqualTo(LoggedInFlowNode.NavTarget.Home)
        assertThat(node.backstack.activeElement).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
    }

    @Test
    fun `a room opened from inside keeps the tab, and back returns there`() = runTest {
        selector.selected.value = HomeTab.Settings
        val node = createNodeAtHome()
        node.attachRoom(roomIdOrAlias = A_ROOM_ID.toRoomIdOrAlias(), clearBackstack = false)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
        assertThat(rootRequests).isEmpty()
    }

    @Test
    fun `a link to a person selects Chats`() = runTest {
        selector.selected.value = HomeTab.Settings
        val node = createNodeAtHome()
        node.attachUser(A_USER_ID_2)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        assertThat(rootRequests).containsExactly(HomeTab.Chats to false)
        assertThat(node.backstack.activeElement).isEqualTo(LoggedInFlowNode.NavTarget.UserProfile(A_USER_ID_2))
    }

    @Test
    fun `a person of Invite to Spiral is over its page, and back twice returns to the tab it was opened from`() = runTest {
        selector.selected.value = HomeTab.Settings
        val node = createNodeAtHome()
        node.backstack.push(LoggedInFlowNode.NavTarget.SpiralInvite)
        runCurrent()
        checkNotNull(fixture?.spiralInviteCallback).openUser(A_USER_ID_2)
        runCurrent()
        assertThat(node.stack())
            .containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.SpiralInvite, LoggedInFlowNode.NavTarget.UserProfile(A_USER_ID_2))
            .inOrder()
        repeat(2) { node.backstack.pop() }
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
        assertThat(rootRequests).isEmpty()
    }

    private fun LoggedInFlowNode.stack() = backstack.elements.value
        .filter { it.targetState != BackStack.State.DESTROYED }
        .map { it.key.navTarget }

    private fun LoggedInFlowNode.homeKey() = backstack.elements.value.first { it.key.navTarget == LoggedInFlowNode.NavTarget.Home }.key

    private fun TestScope.createNodeAtHome(feedCanOpen: (FeedTarget) -> Boolean = { true }): LoggedInFlowNode =
        createNode(FakeFtueService().apply { state.value = FtueState.Complete }, feedCanOpen)
            .apply { parentNodeTestHelper() }

    private fun TestScope.createNode(ftueService: FakeFtueService, feedCanOpen: (FeedTarget) -> Boolean = { true }): LoggedInFlowNode {
        return LoggedInFlowNodeFixture(this, selector, ftueService, feedCanOpen = feedCanOpen)
            .also { fixture = it }
            .createNode()
    }
}
