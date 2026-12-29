/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import android.Manifest
import android.os.Build
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.api.AiConsentEntryPoint
import io.element.android.features.aiconsent.api.AiConsentRequirement
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.features.ftue.impl.sessionverification.FtueSessionVerificationFlowNode.NavTarget
import io.element.android.features.ftue.impl.spiral.SpiralFtueService.StepState
import io.element.android.features.lockscreen.test.FakeLockScreenEntryPoint
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.verification.SessionVerifiedStatus
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.libraries.permissions.test.FakePermissionStateProvider
import io.element.android.services.toolbox.test.sdk.FakeBuildVersionSdkIntProvider
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.TestParentNode
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/** The node's wiring: the entry point, and what its pages' callbacks tell the service. */
class SpiralFtueFlowNodeTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `the entry point makes Spiral's flow node`() = runTest {
        val service = createService()
        val parentNode = TestParentNode.create { buildContext, plugins ->
            SpiralFtueFlowNode(
                buildContext = buildContext,
                plugins = plugins,
                service = service,
                aiConsentEntryPoint = object : AiConsentEntryPoint {
                    override fun createNode(parentNode: Node, buildContext: BuildContext): Node = lambdaError()
                    override fun createToolNode(
                        parentNode: Node,
                        buildContext: BuildContext,
                        toolName: Int,
                        callback: AiConsentEntryPoint.ToolCallback,
                    ): Node = lambdaError()
                },
                lockScreenEntryPoint = FakeLockScreenEntryPoint(),
            )
        }
        assertThat(SpiralFtueEntryPoint().createNode(parentNode, BuildContext.root(null))).isInstanceOf(SpiralFtueFlowNode::class.java)
    }

    @Test
    fun `the notifications page's answer makes the service read again whether to ask`() = runTest {
        val permissions = FakePermissionStateProvider(permissionGranted = false)
        val service = createService(permissions = permissions)
        settle()
        assertThat(service.step.value).isEqualTo(StepState.Page(SpiralFtueStep.Notifications))
        permissions.setPermissionDenied(Manifest.permission.POST_NOTIFICATIONS, true)
        settle()
        // Nothing tells the service but the page
        assertThat(service.step.value).isEqualTo(StepState.Page(SpiralFtueStep.Notifications))
        service.notificationsCallback().onNotificationsOptInFinished()
        settle()
        assertThat(service.step.value).isEqualTo(StepState.Done)
    }

    @Test
    fun `the lock screen's answer makes the service read again`() = runTest {
        val lockScreen = FakeLockScreenService()
        val service = createService(lockScreen = lockScreen)
        settle()
        assertThat(service.step.value).isEqualTo(StepState.Page(SpiralFtueStep.LockScreenSetup))
        lockScreen.setIsPinSetup(true)
        service.lockScreenCallback().onSetupDone()
        settle()
        assertThat(service.step.value).isEqualTo(StepState.Done)
    }

    @Test
    fun `the confirmation's end lets the first run go on`() = runTest {
        val verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified)
        val service = createService(verification = verification)
        settle()
        service.onConfirmationOpen(true)
        verification.emitVerifiedStatus(SessionVerifiedStatus.Verified)
        settle()
        assertThat(service.step.value).isEqualTo(StepState.Page(SpiralFtueStep.IdentityConfirmation))
        service.confirmationCallback().onDone()
        settle()
        assertThat(service.step.value).isEqualTo(StepState.Done)
    }

    // A key given, then Back or a secret that wasn't imported: the choices are here again, and the device is verified a moment later
    @Test
    fun `verified once the choices are back leads on, and nothing is asked again`() = runTest {
        val verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified)
        val service = createService(verification = verification)
        val steps = mutableListOf<StepState>()
        backgroundScope.launch { service.step.collect { steps += it } }
        val backstack = BackStack<NavTarget>(initialElement = NavTarget.Root, savedStateMap = null)
        backgroundScope.launch { backstack.elements.collect { service.onConfirmationOpen(isConfirmationOpen(it)) } }
        settle()
        backstack.push(NavTarget.EnterRecoveryKey)
        settle()
        backstack.pop()
        settle()
        assertThat(steps.last()).isEqualTo(StepState.Page(SpiralFtueStep.IdentityConfirmation))
        steps.clear()
        verification.emitVerifiedStatus(SessionVerifiedStatus.Verified)
        settle()
        assertThat(steps).containsExactly(StepState.Done)
    }

    @Test
    fun `the confirmation is open past its first page, and not while that page leaves`() {
        val backstack = BackStack<NavTarget>(initialElement = NavTarget.Root, savedStateMap = null)
        assertThat(isConfirmationOpen(backstack.elements.value)).isFalse()
        backstack.push(NavTarget.UseAnotherDevice)
        assertThat(isConfirmationOpen(backstack.elements.value)).isTrue()
        backstack.pop()
        assertThat(isConfirmationOpen(backstack.elements.value)).isFalse()
    }

    private fun TestScope.settle() {
        advanceTimeBy(5.milliseconds)
        runCurrent()
    }

    private fun TestScope.createService(
        verification: FakeSessionVerificationService = FakeSessionVerificationService(SessionVerifiedStatus.Verified),
        permissions: FakePermissionStateProvider = FakePermissionStateProvider(permissionGranted = true),
        lockScreen: FakeLockScreenService = FakeLockScreenService().apply { setIsPinSetup(true) },
    ) = SpiralFtueService(
        client = FakeMatrixClient(encryptionService = FakeEncryptionService(getUserIdentityResult = { Result.success(IdentityState.Pinned) })),
        sessionVerificationService = verification,
        aiConsentService = FakeAiConsentService(AiConsentRequirement.NothingToAsk),
        permissionStateProvider = permissions,
        lockScreenService = lockScreen,
        sdkVersionProvider = FakeBuildVersionSdkIntProvider(Build.VERSION_CODES.TIRAMISU),
        signIn = { false },
        sessionCoroutineScope = backgroundScope,
    )
}
