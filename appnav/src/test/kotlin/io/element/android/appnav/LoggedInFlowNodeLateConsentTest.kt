/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.newRoot
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.api.state.SpiralFirstRun
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.test.FakeHomeTabSelector
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** The AI consent asked after the first run is over (A12-A14 § 6.2, W10 § 3.3). */
class LoggedInFlowNodeLateConsentTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val firstRun = object : SpiralFirstRun {
        override val lateConsent = MutableStateFlow(false)
        override val isSettled = MutableStateFlow(true)
    }

    @Test
    fun `a late question covers the open room, which stays under it, and the answer takes it away`() = runTest {
        val node = LoggedInFlowNodeFixture(this, FakeHomeTabSelector(showRootResult = { _, _ -> }), firstRun = firstRun).createNode()
        node.parentNodeTestHelper()
        node.attachRoom(roomIdOrAlias = A_ROOM_ID.toRoomIdOrAlias(), clearBackstack = false)
        val before = node.stack()
        firstRun.lateConsent.value = true
        runCurrent()
        assertThat(node.backstack.activeElement).isEqualTo(LoggedInFlowNode.NavTarget.AiConsent)
        assertThat(node.stack().dropLast(1)).isEqualTo(before)
        // Asked again while up: still one cover
        firstRun.lateConsent.value = false
        firstRun.lateConsent.value = true
        runCurrent()
        assertThat(node.stack().count { it == LoggedInFlowNode.NavTarget.AiConsent }).isEqualTo(1)
        firstRun.lateConsent.value = false
        runCurrent()
        assertThat(node.stack()).isEqualTo(before)
    }

    @Test
    fun `the cover stays on top of what a link, a notification, a tab or a new root opens`() = runTest {
        val node = LoggedInFlowNodeFixture(this, FakeHomeTabSelector(showRootResult = { _, _ -> }), firstRun = firstRun).createNode()
        node.parentNodeTestHelper()
        firstRun.lateConsent.value = true
        runCurrent()
        // A notification or a link to a room
        node.attachRoom(roomIdOrAlias = A_ROOM_ID.toRoomIdOrAlias(), clearBackstack = true)
        runCurrent()
        assertThat(node.backstack.activeElement).isEqualTo(LoggedInFlowNode.NavTarget.AiConsent)
        assertThat(node.stack().dropLast(1).last()).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
        // A route to a tab pops to Home
        node.openTab(HomeTab.Settings)
        runCurrent()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.AiConsent).inOrder()
        // A link to a person
        node.attachUser(A_USER_ID_2)
        runCurrent()
        assertThat(node.backstack.activeElement).isEqualTo(LoggedInFlowNode.NavTarget.AiConsent)
        // Home as the new root, as after the first run went through again
        node.backstack.newRoot(LoggedInFlowNode.NavTarget.Home)
        runCurrent()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.AiConsent).inOrder()
        firstRun.lateConsent.value = false
        runCurrent()
        assertThat(node.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    private fun LoggedInFlowNode.stack() = backstack.elements.value
        .filter { it.targetState != BackStack.State.DESTROYED }
        .map { it.key.navTarget }
}
