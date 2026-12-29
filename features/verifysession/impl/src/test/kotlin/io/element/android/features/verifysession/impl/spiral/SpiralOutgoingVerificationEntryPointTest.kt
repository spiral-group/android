/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.verifysession.impl.spiral

import androidx.activity.ComponentActivity
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.node
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.verifysession.api.OutgoingVerificationEntryPoint
import io.element.android.features.verifysession.impl.outgoing.OutgoingVerificationNode
import io.element.android.features.verifysession.impl.outgoing.createOutgoingVerificationPresenter
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.childNode
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.verification.VerificationRequest
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.TestParentNode
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SpiralOutgoingVerificationEntryPointTest : RobolectricTest() {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @Test
    fun `an agent is refused on any server, a person and this device's own are verified as before`() {
        for (agent in listOf("@assistant-ann:spiral.md", "@agent-shop:spiral.md", "@assistant-bob:example.org")) {
            assertWithMessage(agent).that(createNode(user(agent))).isInstanceOf(RefusedVerificationNode::class.java)
        }
        for (person in listOf("@ann:spiral.md", "@assistant:spiral.md", "@agentsmith:example.org")) {
            assertWithMessage(person).that(createNode(user(person))).isInstanceOf(OutgoingVerificationNode::class.java)
        }
        assertThat(createNode(VerificationRequest.Outgoing.CurrentSession)).isInstanceOf(OutgoingVerificationNode::class.java)
    }

    @Test
    fun `a page that refuses goes back to the one it was opened from`() = runAndroidComposeUiTest<ComponentActivity> {
        val flow = ProfileFlowNode(BuildContext.root(null))
        flow.parentNodeTestHelper()
        flow.backstack.push(Page.Verify)
        val page = flow.childNode(Page.Verify)!!
        setContent { page.View(Modifier) }
        waitForIdle()
        assertThat(flow.backstack.activeElement).isEqualTo(Page.Profile)
    }

    private fun user(id: String) = VerificationRequest.Outgoing.User(UserId(id))

    private fun createNode(request: VerificationRequest.Outgoing): Node = SpiralOutgoingVerificationEntryPoint().createNode(
        parentNode = TestParentNode.create { buildContext, plugins ->
            OutgoingVerificationNode(
                buildContext,
                plugins,
                presenterFactory = { _, _ -> createOutgoingVerificationPresenter(verificationRequest = request) },
                ownDeviceRefusalPresenter = anOwnDeviceRefusalPresenter(),
            )
        },
        buildContext = BuildContext.root(null),
        params = OutgoingVerificationEntryPoint.Params(showDeviceVerifiedScreen = true, verificationRequest = request),
        callback = NoCallback,
    )

    private object NoCallback : OutgoingVerificationEntryPoint.Callback {
        override fun navigateToLearnMoreAboutEncryption() = lambdaError()

        override fun onBack() = lambdaError()

        override fun onDone() = lambdaError()
    }

    private enum class Page { Profile, Verify }

    private class ProfileFlowNode(buildContext: BuildContext) : BaseFlowNode<Page>(
        backstack = BackStack(initialElement = Page.Profile, savedStateMap = null),
        buildContext = buildContext,
        plugins = emptyList(),
    ) {
        override fun resolve(navTarget: Page, buildContext: BuildContext): Node = when (navTarget) {
            Page.Profile -> node(buildContext) {}
            Page.Verify -> RefusedVerificationNode(buildContext)
        }

        @Composable
        override fun View(modifier: Modifier) {
            BackstackView(modifier)
        }
    }
}
