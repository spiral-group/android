/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl

import android.app.Activity
import android.os.Looper
import androidx.lifecycle.Lifecycle
import com.bumble.appyx.core.children.nodeOrNull
import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.build
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.test.FakeAgeCheck
import io.element.android.features.agecheck.test.FakeAppClosed
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.features.links.test.FakePendingInviteStore
import io.element.android.features.login.api.LoginEntryPoint
import io.element.android.features.login.impl.accountprovider.anAccountProviderDataSource
import io.element.android.features.login.impl.classic.FakeElementClassicConnection
import io.element.android.features.login.impl.screens.onboarding.createLoginModePresenter
import io.element.android.features.login.impl.screens.start.SpiralSignInRequest
import io.element.android.features.login.impl.screens.start.SpiralStartNode
import io.element.android.features.login.impl.screens.start.SpiralStartPresenter
import io.element.android.features.preferences.test.FakePreferencesEntryPoint
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.matrix.api.auth.OAuthDetails
import io.element.android.libraries.matrix.test.auth.FakeMatrixAuthenticationService
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.api.OAuthActionFlow
import io.element.android.libraries.oauth.test.FakeOAuthActionFlow
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.time.Duration

@OptIn(ExperimentalCoroutinesApi::class)
class SpiralLoginFlowNodeTest : RobolectricTest() {
    @get:Rule
    val warmUpRule = WarmUpRule()

    /** Upstream cancels the request 5 s after the app is back, also the one that was started meanwhile. */
    @Test
    fun `nothing is posted after the page was opened, however long nothing comes back`() = runTest {
        val actions = FakeOAuthActionFlow()
        val posted = mutableListOf<OAuthAction?>()
        backgroundScope.launch { actions.collect { posted.add(it) } }
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val node = createNode(actions, backgroundScope)
        assertThat(node.waitForStart()).isInstanceOf(SpiralStartNode::class.java)
        node.updateLifecycleState(Lifecycle.State.RESUMED)
        // Its View gives it the activity
        LoginFlowNode::class.java.getDeclaredField("activity").apply { isAccessible = true }.set(node, activity)
        LoginFlowNode::class.java.getDeclaredMethod("navigateToMas", OAuthDetails::class.java).apply { isAccessible = true }
            .invoke(node, OAuthDetails("https://auth.example"))
        assertThat(shadowOf(activity).nextStartedActivity.dataString).isEqualTo("https://auth.example")
        node.updateLifecycleState(Lifecycle.State.CREATED)
        node.updateLifecycleState(Lifecycle.State.RESUMED)
        // The node's scope is on the main looper
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(60))
        runCurrent()
        assertThat(posted).containsExactly(null)
    }

    private fun LoginFlowNode.waitForStart() = children.value.values.first().nodeOrNull

    private fun createNode(actions: OAuthActionFlow, scope: CoroutineScope): LoginFlowNode {
        val graph = NodeFactoriesBindings {
            mapOf(
                SpiralStartNode::class to AssistedNodeFactory { buildContext, plugins ->
                    SpiralStartNode(buildContext, plugins, createStartPresenter(actions))
                }
            )
        }
        return LoginFlowNode(
            buildContext = BuildContext(
                ancestryInfo = AncestryInfo.Child(anchor = FakeParentNode(graph)),
                savedStateMap = null,
                customisations = NodeCustomisationDirectoryImpl(),
            ),
            plugins = listOf(
                LoginFlowNode.Params(accountProvider = null, loginHint = null),
                object : LoginEntryPoint.Callback {
                    override fun navigateToBugReport() = lambdaError()
                    override fun onDone() = lambdaError()
                },
            ),
            accountProviderDataSource = anAccountProviderDataSource(),
            oAuthActionFlow = actions,
            appCoroutineScope = scope,
            elementClassicConnection = FakeElementClassicConnection(),
            preferencesEntryPoint = FakePreferencesEntryPoint(),
        ).apply { build() }
    }

    private fun createStartPresenter(actions: OAuthActionFlow) = SpiralStartPresenter(
        ageCheck = FakeAgeCheck(),
        appClosed = FakeAppClosed(),
        buildMeta = aBuildMeta(),
        enterpriseService = FakeEnterpriseService(),
        accountProviderDataSource = anAccountProviderDataSource(),
        loginModePresenter = createLoginModePresenter(oAuthActionFlow = actions),
        authenticationService = FakeMatrixAuthenticationService(),
        oAuthActionFlow = actions,
        pendingInviteStore = FakePendingInviteStore(),
        request = SpiralSignInRequest(),
    )
}
