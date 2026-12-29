/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.ftue.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.bumble.appyx.core.composable.PermanentChild
import com.bumble.appyx.core.integration.NodeHost
import com.bumble.appyx.core.integrationpoint.IntegrationPointStub
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.navigation.model.permanent.PermanentNavModel
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.ParentNode
import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.impl.sessionverification.FtueSessionVerificationFlowNode
import io.element.android.features.ftue.impl.sessionverification.choosemode.ChooseSelfVerificationModeNode
import io.element.android.features.ftue.impl.sessionverification.choosemode.ChooseSelfVerificationModePresenter
import io.element.android.features.logout.api.direct.aDirectLogoutState
import io.element.android.features.securebackup.api.SecureBackupSetupEntryPoint
import io.element.android.features.securebackup.impl.DefaultSecureBackupEntryPoint
import io.element.android.features.securebackup.impl.SecureBackupFlowNode
import io.element.android.features.securebackup.impl.enter.SecureBackupEnterRecoveryKeyNode
import io.element.android.features.securebackup.impl.enter.SecureBackupEnterRecoveryKeyPresenter
import io.element.android.features.securebackup.impl.tools.RecoveryKeyTools
import io.element.android.features.verifysession.api.OutgoingVerificationEntryPoint
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.di.DependencyInjectionGraphOwner
import io.element.android.libraries.matrix.api.encryption.EncryptionService
import io.element.android.libraries.matrix.api.encryption.RecoveryKeyException
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.pressBack
import io.element.android.tests.testutils.pressBackKey
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.junit.Test
import io.element.android.features.securebackup.impl.R as SecureBackupR

/**
 * «Confirm it's you» and the page of the recovery key, both real, with their flows. The encryption service keeps a failure for «Confirm it's
 * you» only when whoever asked has left, so Back on the key's page must cancel its asking (seen on the staging walk, 2026-12-24).
 */
class KeyLeftBeforeItFailedTest : RobolectricTest() {
    @Test
    fun `Back while a key is checked, by its arrow or the system's, and its failure is told over the choices`() {
        for (goBack in listOf<AndroidComposeUiTest<ComponentActivity>.() -> Unit>({ pressBack() }, { pressBackKey() })) {
            val encryption = SlowRecovery()
            runAndroidComposeUiTest<ComponentActivity> {
                setContent { NodeHost(integrationPoint = IntegrationPointStub()) { Host(it, encryption) } }
                clickOn(SpiralStrings.screen_identity_confirmation_use_recovery_key_spiral)
                waitUntilExactlyOneExists(hasText(activity!!.getString(SecureBackupR.string.screen_recovery_key_confirm_title)))
                onNodeWithTag(TestTags.recoveryKey.value).performTextInput("a key")
                clickOn(CommonStrings.action_continue)
                waitForIdle()
                assertThat(encryption.fake.isRecovering.value).isTrue()

                goBack()
                waitUntilDoesNotExist(hasText(activity!!.getString(SecureBackupR.string.screen_recovery_key_confirm_title)))
                val refusal = hasText(activity!!.getString(SpiralStrings.screen_recovery_key_confirm_error_title_spiral))
                waitUntilDoesNotExist(refusal)
                encryption.answer.complete(RecoveryKeyException.KeyRefused())
                waitUntilExactlyOneExists(refusal)
                clickOn(CommonStrings.action_ok)
                waitUntilDoesNotExist(refusal)
            }
        }
    }

    /** As Rust's service (its own test: `RustEncryptionServiceTest`): a recovery ends though its asker left, and only then is its failure kept. */
    private class SlowRecovery(
        val fake: FakeEncryptionService = FakeEncryptionService().apply {
            recoveryStateStateFlow.value = RecoveryState.INCOMPLETE
            hasDevicesToVerifyAgainst.value = AsyncData.Success(false)
        },
    ) : EncryptionService by fake {
        val answer = CompletableDeferred<RecoveryKeyException>()

        override suspend fun recover(recoveryKey: String): Result<Unit> {
            val asking = currentCoroutineContext()
            return withContext(NonCancellable) {
                fake.isRecovering.value = true
                val failure = answer.await()
                fake.isRecovering.value = false
                if (!asking.isActive) fake.unsaidRecoveryFailure.value = failure
                Result.failure(failure)
            }
        }
    }

    /** The graph the flows find their pages in, and the first run's flow itself. */
    private class Host(buildContext: BuildContext, private val encryption: EncryptionService) :
        ParentNode<String>(navModel = PermanentNavModel(navTargets = setOf("flow"), savedStateMap = buildContext.savedStateMap), buildContext = buildContext),
        DependencyInjectionGraphOwner {
        override val graph: Any = NodeFactoriesBindings {
            mapOf(
                ChooseSelfVerificationModeNode::class to AssistedNodeFactory { context, plugins ->
                    ChooseSelfVerificationModeNode(context, plugins, ChooseSelfVerificationModePresenter(FakeMatrixClient(), encryption))
                },
                SecureBackupFlowNode::class to AssistedNodeFactory { context, plugins ->
                    SecureBackupFlowNode(
                        context,
                        plugins,
                        object : SecureBackupSetupEntryPoint {
                            override fun createNode(parentNode: Node, buildContext: BuildContext, inputs: SecureBackupSetupEntryPoint.Inputs) = lambdaError()
                        },
                    )
                },
                SecureBackupEnterRecoveryKeyNode::class to AssistedNodeFactory { context, plugins ->
                    SecureBackupEnterRecoveryKeyNode(context, plugins, SecureBackupEnterRecoveryKeyPresenter(encryption, RecoveryKeyTools()))
                },
            )
        }

        override fun resolve(navTarget: String, buildContext: BuildContext): Node = FtueSessionVerificationFlowNode(
            buildContext = buildContext,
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
            secureBackupEntryPoint = DefaultSecureBackupEntryPoint(),
            directLogoutPresenter = { aDirectLogoutState() },
            directLogoutView = {},
            sessionVerificationService = FakeSessionVerificationService(),
        )

        @Composable
        override fun View(modifier: Modifier) = PermanentChild(permanentNavModel = navModel as PermanentNavModel<String>, navTarget = "flow")
    }
}
