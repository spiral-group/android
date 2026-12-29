/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.sessionverification

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.push
import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.impl.sessionverification.FtueSessionVerificationFlowNode.NavTarget
import io.element.android.features.logout.api.direct.aDirectLogoutState
import io.element.android.features.securebackup.api.SecureBackupEntryPoint
import io.element.android.features.verifysession.api.OutgoingVerificationEntryPoint
import io.element.android.libraries.matrix.api.verification.SessionVerifiedStatus
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.libraries.ui.common.nodes.emptyNode
import io.element.android.tests.testutils.lambda.lambdaError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/** Where a recovery key the account took leads: on by the device's own status, never by the key's answer alone. */
class FtueSessionVerificationFlowNodeTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified)
    private lateinit var keyPage: SecureBackupEntryPoint.Callback

    @Test
    fun `a key that verified the device leads to the confirmed page, though its status comes a moment later`() = runTest {
        val node = aNodeAfterTheKey()
        advanceTimeBy(500.milliseconds)
        verification.emitVerifiedStatus(SessionVerifiedStatus.Verified)
        runCurrent()
        assertThat(node.backstack.activeElement).isEqualTo(NavTarget.UseAnotherDevice)
    }

    @Test
    fun `a right key that left the device unverified leads back to the choices`() = runTest {
        val node = aNodeAfterTheKey()
        advanceTimeBy(1_100.milliseconds)
        assertThat(node.backstack.activeElement).isEqualTo(NavTarget.Root)
        assertThat(node.backstack.elements.value.filter { it.targetState != BackStack.State.DESTROYED }).hasSize(1)
    }

    private fun TestScope.aNodeAfterTheKey(): FtueSessionVerificationFlowNode {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val node = FtueSessionVerificationFlowNode(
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
                ): Node {
                    keyPage = callback
                    return emptyNode(buildContext)
                }
            },
            directLogoutPresenter = { aDirectLogoutState() },
            directLogoutView = {},
            sessionVerificationService = verification,
        )
        node.backstack.push(NavTarget.EnterRecoveryKey)
        node.resolve(NavTarget.EnterRecoveryKey, BuildContext.root(null))
        keyPage.onDone()
        runCurrent()
        return node
    }
}
