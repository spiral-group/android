/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.routes

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.core.children.ChildEntry
import com.bumble.appyx.core.children.ChildEntryMap
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.EmptyNodeView
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.api.SessionVerificationKeptStep
import io.element.android.features.messages.impl.MessagesFlowNode.NavTarget
import io.element.android.libraries.architecture.spiral.KeptForms
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** AGENT-PLATFORM (1.0.5, iOS `75c427dfeb`): which of a chat's forms a route from outside waits for, and when it goes on. */
class ChatFormsKeptFromRoutesTest : RobolectricTest() {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val backstack = BackStack<NavTarget>(initialElement = NavTarget.Messages(focusedEventId = null), savedStateMap = null)
    private val children = MutableStateFlow<ChildEntryMap<NavTarget>>(emptyMap())

    // The verification's own flow, by node: whether it shows the recovery key or the reset
    private val verificationOnKeptStep = MutableStateFlow(false)
    private val verificationNode = Node(BuildContext.root(null), view = EmptyNodeView)
    private val steps = SessionVerificationKeptStep { node -> if (node === verificationNode) verificationOnKeptStep else MutableStateFlow(false) }

    private val forms = KeptForms()

    @Test
    fun `report a message holds a route from outside, and lets go when it is sent or cancelled`() = runTest {
        val held = watch()
        backstack.push(NavTarget.ReportMessage(AN_EVENT_ID, A_USER_ID))
        runCurrent()
        assertThat(held.last()).isTrue()

        backstack.pop()
        runCurrent()
        assertThat(held.last()).isFalse()
    }

    @Test
    fun `the verification holds a route only on its recovery key or reset`() = runTest {
        val held = watch()
        backstack.push(NavTarget.VerifyThisSession)
        children.value = mapOf(backstack.elements.value.last().key to ChildEntry.Initialized(backstack.elements.value.last().key, verificationNode))
        runCurrent()
        assertThat(held.last()).isFalse()

        verificationOnKeptStep.value = true
        runCurrent()
        assertThat(held.last()).isTrue()

        // Back to the chooser, or the reset done: the route goes on
        verificationOnKeptStep.value = false
        runCurrent()
        assertThat(held.last()).isFalse()
    }

    @Test
    fun `the chat's other screens hold nothing`() = runTest {
        val held = watch()
        backstack.push(NavTarget.PinnedMessagesList)
        backstack.push(NavTarget.Catalogue(templateId = null))
        runCurrent()
        assertThat(held.last()).isFalse()
    }

    @Test
    fun `a route waiting for the report goes on when the report is closed`() = runTest {
        forms.holdWhile(this@ChatFormsKeptFromRoutesTest, formRoutesWaitFor(backstack.elements, children, steps), backgroundScope)
        backstack.push(NavTarget.ReportMessage(AN_EVENT_ID, A_USER_ID))
        runCurrent()
        val route = async { forms.awaitNone() }
        runCurrent()
        assertThat(route.isCompleted).isFalse()

        backstack.pop()
        runCurrent()
        assertThat(route.await()).isTrue()
    }

    @Test
    fun `a chat that ends under its report lets a waiting route go on`() = runTest {
        val chat = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        forms.holdWhile(this@ChatFormsKeptFromRoutesTest, formRoutesWaitFor(backstack.elements, children, steps), chat)
        backstack.push(NavTarget.ReportMessage(AN_EVENT_ID, A_USER_ID))
        runCurrent()
        val route = async { forms.awaitNone() }
        runCurrent()
        assertThat(route.isCompleted).isFalse()

        // Left, banned or turned into a space: the chat's flow is destroyed, its scope with it
        chat.cancel()
        runCurrent()
        assertThat(route.await()).isTrue()
    }

    private fun TestScope.watch(): List<Boolean> {
        val held = mutableListOf<Boolean>()
        formRoutesWaitFor(backstack.elements, children, steps).onEach { held += it }.launchIn(backgroundScope)
        runCurrent()
        return held
    }
}
