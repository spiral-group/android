/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.logout.impl.spiral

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
import io.element.android.features.logout.api.LogoutEntryPoint
import io.element.android.features.logout.impl.LogoutFlowNode
import io.element.android.features.logout.impl.LogoutNode
import io.element.android.features.logout.impl.LogoutPresenter
import io.element.android.features.logout.impl.R
import io.element.android.features.logout.impl.createLogoutPresenter
import io.element.android.features.securebackup.impl.DefaultSecureBackupRecoveryKeyEntryPoint
import io.element.android.features.securebackup.impl.check.SecureBackupCheckKeyNode
import io.element.android.features.securebackup.impl.check.SecureBackupCheckKeyPresenter
import io.element.android.features.securebackup.impl.tools.RecoveryKeyTools
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.di.DependencyInjectionGraphOwner
import io.element.android.libraries.matrix.api.encryption.BackupState
import io.element.android.libraries.matrix.api.encryption.BackupUploadState
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.pressBack
import io.element.android.tests.testutils.pressBackKey
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import io.element.android.features.securebackup.impl.R as SecureBackupR

/** The sign-out of one's only device by way of checking the recovery key, every page and the flow real (the staging walk, 2026-12-24). */
class BackAfterARightKeyTest : RobolectricTest() {
    private var signedOut = 0

    /** The keys are backed up, so that going on would sign out at once. */
    private val encryption = FakeEncryptionService().apply {
        hasDevicesToVerifyAgainst.value = AsyncData.Success(false)
        recoveryStateStateFlow.value = RecoveryState.ENABLED
        backupStateStateFlow.value = BackupState.ENABLED
        givenWaitForBackupUploadSteadyStateFlow(MutableStateFlow(BackupUploadState.Done))
    }

    @Test
    fun `Back after a right key, by its arrow or the system's, leads to the page before, and nobody is signed out`() {
        for (goBack in listOf<AndroidComposeUiTest<ComponentActivity>.() -> Unit>({ pressBack() }, { pressBackKey() })) {
            afterARightKey {
                goBack()
                waitUntilDoesNotExist(hasText(activity!!.getString(SecureBackupR.string.screen_recovery_key_check_success_title)))
                waitUntilExactlyOneExists(hasText(activity!!.getString(R.string.screen_signout_save_recovery_key_title)))
                mainClock.advanceTimeBy(5_000)
                assertThat(signedOut).isEqualTo(0)
            }
        }
    }

    // What the test above would see if Back did as the button
    @Test
    fun `going on after a right key signs out`() = afterARightKey {
        clickOn(R.string.screen_signout_save_recovery_key_action_continue)
        waitUntil { signedOut == 1 }
    }

    private fun afterARightKey(test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        setContent { NodeHost(integrationPoint = IntegrationPointStub(), factory = ::Host) }
        waitUntilExactlyOneExists(hasText(activity!!.getString(R.string.screen_signout_save_recovery_key_title)))
        clickOn(R.string.screen_signout_save_recovery_key_action_check)
        waitUntilExactlyOneExists(hasText(activity!!.getString(SecureBackupR.string.screen_recovery_key_check_key_title)))
        onNodeWithTag(TestTags.recoveryKey.value).performTextInput("a key")
        clickOn(CommonStrings.action_continue)
        waitUntilExactlyOneExists(hasText(activity!!.getString(SecureBackupR.string.screen_recovery_key_check_success_title)))
        test()
    }

    /** The graph the flow finds its pages in, and the flow itself. */
    private inner class Host(buildContext: BuildContext) :
        ParentNode<String>(navModel = PermanentNavModel(navTargets = setOf("flow"), savedStateMap = buildContext.savedStateMap), buildContext = buildContext),
        DependencyInjectionGraphOwner {
        private val client = FakeMatrixClient(encryptionService = encryption).apply { logoutLambda = { _, _ -> signedOut++ } }

        override val graph: Any = NodeFactoriesBindings {
            mapOf(
                LogoutNode::class to AssistedNodeFactory { context, plugins ->
                    LogoutNode(
                        buildContext = context,
                        plugins = plugins,
                        presenterFactory = object : LogoutPresenter.Factory {
                            override fun create(removeOnceKeysAreBackedUp: Boolean) =
                                createLogoutPresenter(client, encryption, removeOnceKeysAreBackedUp = removeOnceKeysAreBackedUp)
                        },
                        signOutWaitPresenter = SignOutWaitPresenter(client, encryption) { 0L },
                    )
                },
                SecureBackupCheckKeyNode::class to AssistedNodeFactory { context, plugins ->
                    SecureBackupCheckKeyNode(context, plugins, SecureBackupCheckKeyPresenter(encryption, RecoveryKeyTools()))
                },
            )
        }

        override fun resolve(navTarget: String, buildContext: BuildContext): Node = LogoutFlowNode(
            buildContext = buildContext,
            plugins = listOf(object : LogoutEntryPoint.Callback {
                override fun navigateToSecureBackup() = lambdaError()
                override fun onDismiss() = lambdaError()
            }),
            recoveryKeyEntryPoint = DefaultSecureBackupRecoveryKeyEntryPoint(),
        )

        @Composable
        override fun View(modifier: Modifier) = PermanentChild(permanentNavModel = navModel as PermanentNavModel<String>, navTarget = "flow")
    }
}
