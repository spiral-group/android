/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.api.AgentsInitialTarget
import io.element.android.features.ftue.api.invitewelcome.Inviter
import io.element.android.features.ftue.api.state.SpiralFirstRun
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.test.FakeHomeTabSelector
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.test.A_ROOM_ID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** A12-4: the invite welcome covers what is on screen once the first run has settled and no other cover is up (W10 § 3.7). */
class LoggedInFlowNodeInviteWelcomeTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val firstRun = object : SpiralFirstRun {
        override val lateConsent = MutableStateFlow(false)
        override val isSettled = MutableStateFlow(false)
    }
    private val emma = Inviter(UserId("@emma:spiral.md"), "Emma", null)
    private val welcome = LoggedInFlowNode.NavTarget.InviteWelcome(emma)

    @Test
    fun `the welcome's target, which the navigation logs, names nobody`() {
        assertThat(welcome.toString()).isEqualTo("InviteWelcome(inviter=Inviter)")
    }

    @Test
    fun `an owed welcome waits for the first run to settle, then covers the open room, and goes when closed`() = runTest {
        val fixture = LoggedInFlowNodeFixture(this, FakeHomeTabSelector(showRootResult = { _, _ -> }), firstRun = firstRun)
        val node = fixture.createNode()
        node.parentNodeTestHelper()
        node.attachRoom(roomIdOrAlias = A_ROOM_ID.toRoomIdOrAlias(), clearBackstack = false)
        val before = node.stack()
        fixture.inviteWelcomeOffers.offer.value = emma
        runCurrent()
        assertThat(node.stack()).doesNotContain(welcome)
        firstRun.isSettled.value = true
        runCurrent()
        assertThat(node.backstack.activeElement).isEqualTo(welcome)
        assertThat(node.stack().dropLast(1)).isEqualTo(before)
        // Later, or a chat opened: the offer is closed and the cover goes
        fixture.inviteWelcomeOffers.onClosed()
        runCurrent()
        assertThat(node.stack()).isEqualTo(before)
    }

    // Review finding 2
    @Test
    fun `a room opened while the welcome is up goes under it, and Back from the room never lands on it`() = runTest {
        firstRun.isSettled.value = true
        val fixture = LoggedInFlowNodeFixture(this, FakeHomeTabSelector(showRootResult = { _, _ -> }), firstRun = firstRun)
        val node = fixture.createNode()
        node.parentNodeTestHelper()
        fixture.inviteWelcomeOffers.offer.value = emma
        runCurrent()
        assertThat(node.backstack.activeElement).isEqualTo(welcome)
        // A link or a notification opens a room
        node.attachRoom(roomIdOrAlias = A_ROOM_ID.toRoomIdOrAlias(), clearBackstack = false)
        runCurrent()
        assertThat(node.backstack.activeElement).isEqualTo(welcome)
        assertThat(node.stack().count { it == welcome }).isEqualTo(1)
        assertThat(node.stack().dropLast(1).last()).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
        fixture.inviteWelcomeOffers.onClosed()
        runCurrent()
        assertThat(node.backstack.activeElement).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
        node.backstack.pop()
        runCurrent()
        assertThat(node.stack()).doesNotContain(welcome)
        assertThat(node.backstack.activeElement).isEqualTo(LoggedInFlowNode.NavTarget.Home)
    }

    // Review finding 7: a double tap on a row that asks for a route. Appyx's Push isn't applicable to the page on top, so the
    // second is dropped; this guards it
    @Test
    fun `a route asked for twice opens its page once`() = runTest {
        firstRun.isSettled.value = true
        val fixture = LoggedInFlowNodeFixture(this, FakeHomeTabSelector(showRootResult = { _, _ -> }), firstRun = firstRun)
        val node = fixture.createNode()
        node.parentNodeTestHelper()
        runCurrent()
        val route = HomeRoute.Agents(AgentsInitialTarget.Usage(AgentId.of("pa-1")))
        fixture.homeRoutes.open(route)
        fixture.homeRoutes.open(route)
        runCurrent()
        assertThat(node.stack().count { it == LoggedInFlowNode.NavTarget.Agents(AgentsInitialTarget.Usage(AgentId.of("pa-1"))) }).isEqualTo(1)
    }

    @Test
    fun `not over the late AI consent, but after it`() = runTest {
        firstRun.isSettled.value = true
        val fixture = LoggedInFlowNodeFixture(this, FakeHomeTabSelector(showRootResult = { _, _ -> }), firstRun = firstRun)
        val node = fixture.createNode()
        node.parentNodeTestHelper()
        firstRun.lateConsent.value = true
        runCurrent()
        fixture.inviteWelcomeOffers.offer.value = emma
        runCurrent()
        assertThat(node.stack()).doesNotContain(welcome)
        firstRun.lateConsent.value = false
        runCurrent()
        assertThat(node.backstack.activeElement).isEqualTo(welcome)
    }

    private fun LoggedInFlowNode.stack() = backstack.elements.value
        .filter { it.targetState != BackStack.State.DESTROYED }
        .map { it.key.navTarget }
}
