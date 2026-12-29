/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.newRoot
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.impl.sessionverification.FtueSessionVerificationFlowNode
import io.element.android.features.ftue.impl.sessionverification.FtueSessionVerificationFlowNode.NavTarget
import io.element.android.features.logout.api.direct.aDirectLogoutState
import io.element.android.features.securebackup.api.SecureBackupEntryPoint
import io.element.android.features.verifysession.api.OutgoingVerificationEntryPoint
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.libraries.ui.common.nodes.emptyNode
import io.element.android.tests.testutils.lambda.lambdaError
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** AGENT-PLATFORM (1.0.5): which steps of this session's verification a route from outside waits for. */
class DefaultSessionVerificationKeptStepTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `the recovery key and the reset are kept, the chooser and another device are not`() {
        val backstack = BackStack<NavTarget>(initialElement = NavTarget.Root, savedStateMap = null)
        assertThat(isOnKeptStep(backstack.elements.value)).isFalse()
        backstack.push(NavTarget.UseAnotherDevice)
        assertThat(isOnKeptStep(backstack.elements.value)).isFalse()
        backstack.newRoot(NavTarget.Root)
        backstack.push(NavTarget.EnterRecoveryKey)
        assertThat(isOnKeptStep(backstack.elements.value)).isTrue()
        backstack.newRoot(NavTarget.Root)
        backstack.push(NavTarget.ResetIdentity)
        assertThat(isOnKeptStep(backstack.elements.value)).isTrue()
    }

    @Test
    fun `back from the recovery key to the chooser lets go at once`() {
        val backstack = BackStack<NavTarget>(initialElement = NavTarget.Root, savedStateMap = null)
        backstack.push(NavTarget.EnterRecoveryKey)
        backstack.pop()
        assertThat(isOnKeptStep(backstack.elements.value)).isFalse()
    }

    @Test
    fun `a key that verified the session leaves for the confirmed page, which holds nothing`() {
        val backstack = BackStack<NavTarget>(initialElement = NavTarget.Root, savedStateMap = null)
        backstack.push(NavTarget.EnterRecoveryKey)
        backstack.newRoot(NavTarget.UseAnotherDevice)
        assertThat(isOnKeptStep(backstack.elements.value)).isFalse()
    }

    @Test
    fun `the flow made for a chat tells its steps as they change`() = runTest {
        val node = aVerificationFlowNode()
        val steps = DefaultSessionVerificationKeptStep()
        assertThat(steps.isOnKeptStep(node).first()).isFalse()
        node.backstack.push(NavTarget.EnterRecoveryKey)
        assertThat(steps.isOnKeptStep(node).first()).isTrue()
    }

    @Test
    fun `any other node holds nothing`() = runTest {
        assertThat(DefaultSessionVerificationKeptStep().isOnKeptStep(emptyNode(BuildContext.root(null))).first()).isFalse()
    }

    private fun aVerificationFlowNode() = FtueSessionVerificationFlowNode(
        buildContext = BuildContext.root(null),
        plugins = listOf(object : FtueSessionVerificationFlowNode.Callback {
            override fun onDone() = lambdaError()
        }),
        outgoingVerificationEntryPoint = object : OutgoingVerificationEntryPoint {
            override fun createNode(
                parentNode: Node,
                buildContext: BuildContext,
                params: OutgoingVerificationEntryPoint.Params,
                callback: OutgoingVerificationEntryPoint.Callback,
            ) = lambdaError()
        },
        secureBackupEntryPoint = object : SecureBackupEntryPoint {
            override fun createNode(
                parentNode: Node,
                buildContext: BuildContext,
                params: SecureBackupEntryPoint.Params,
                callback: SecureBackupEntryPoint.Callback,
            ) = lambdaError()
        },
        directLogoutPresenter = { aDirectLogoutState() },
        directLogoutView = {},
        sessionVerificationService = FakeSessionVerificationService(), // AGENT-PLATFORM
    )
}
