/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)

package io.element.android.features.securebackup.impl.reset

import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.lifecycle.Lifecycle
import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.build
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.api.SessionEnterpriseService
import io.element.android.features.securebackup.impl.reset.root.ResetIdentityRootNode
import io.element.android.features.securebackup.impl.reset.root.ResetIdentityRootPresenter
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.Rule
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/** A reset asked for beside a running recovery waits for it, for minutes on a slow link, and must not run once the person left. */
class ResetIdentityFlowNodeTest : RobolectricTest() {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val scope = TestScope()
    private var resets = 0
    private val encryptionService = FakeEncryptionService(
        startIdentityResetLambda = {
            resets++
            Result.success(null)
        }
    ).apply { isRecovering.value = true }
    private val manager = ResetIdentityFlowManager(encryptionService, scope.backgroundScope)

    @Test
    fun `leaving the reset's pages takes back a reset that waits`() {
        val node = createNode()
        node.updateLifecycleState(Lifecycle.State.RESUMED)
        manager.getResetHandle()
        node.updateLifecycleState(Lifecycle.State.DESTROYED)
        scope.runCurrent()
        assertThat(resets).isEqualTo(0)
    }

    @Test
    fun `closing the wait with Back takes back a reset that waits`() = runAndroidComposeUiTest<ComponentActivity> {
        val node = createNode()
        setContent { node.View(Modifier) }
        manager.getResetHandle()
        waitForIdle()
        val wait = ShadowDialog.getLatestDialog()
        assertThat(wait.isShowing).isTrue()
        @Suppress("DEPRECATION")
        wait.onBackPressed()
        waitForIdle()
        assertThat(wait.isShowing).isFalse()
        scope.runCurrent()
        assertThat(resets).isEqualTo(0)
    }

    private fun createNode() = ResetIdentityFlowNode(
        buildContext = BuildContext(
            ancestryInfo = AncestryInfo.Child(anchor = FakeParentNode(graph)),
            savedStateMap = null,
            customisations = NodeCustomisationDirectoryImpl(),
        ),
        plugins = listOf(
            object : ResetIdentityFlowNode.Callback {
                override fun onDone() = lambdaError()
                override fun onSignOut() = lambdaError()
            }
        ),
        resetIdentityFlowManager = manager,
        sessionCoroutineScope = scope.backgroundScope,
        sessionEnterpriseService = object : SessionEnterpriseService {
            override suspend fun init() = lambdaError()
            override suspend fun isElementCallAvailable() = lambdaError()
            override suspend fun tweakMasUrl(url: String) = lambdaError()
            override suspend fun isEncryptionDisabledByHomeserver() = lambdaError()
            override suspend fun arePublicRoomsDisabledByHomeserver() = lambdaError()
        },
    ).apply { build() }

    private val graph = NodeFactoriesBindings {
        mapOf(
            ResetIdentityRootNode::class to AssistedNodeFactory { buildContext, plugins ->
                ResetIdentityRootNode(
                    buildContext,
                    plugins,
                    ResetIdentityRootPresenter(FakeMatrixClient(), encryptionService, FakeSessionVerificationService()),
                )
            }
        )
    }
}
