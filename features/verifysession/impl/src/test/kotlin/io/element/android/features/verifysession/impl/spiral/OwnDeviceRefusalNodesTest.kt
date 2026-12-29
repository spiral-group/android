/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.verifysession.impl.spiral

import androidx.activity.ComponentActivity
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runAndroidComposeUiTest
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.google.common.truth.Truth.assertThat
import io.element.android.features.verifysession.api.IncomingVerificationEntryPoint
import io.element.android.features.verifysession.api.OutgoingVerificationEntryPoint
import io.element.android.features.verifysession.impl.incoming.IncomingVerificationNode
import io.element.android.features.verifysession.impl.incoming.anIncomingSessionVerificationRequest
import io.element.android.features.verifysession.impl.incoming.anIncomingUserVerificationRequest
import io.element.android.features.verifysession.impl.incoming.createPresenter
import io.element.android.features.verifysession.impl.outgoing.OutgoingVerificationNode
import io.element.android.features.verifysession.impl.outgoing.anOutgoingSessionVerificationRequest
import io.element.android.features.verifysession.impl.outgoing.anOutgoingUserVerificationRequest
import io.element.android.features.verifysession.impl.outgoing.createOutgoingVerificationPresenter
import io.element.android.libraries.matrix.api.spiral.verification.SpiralVerificationFailure
import io.element.android.libraries.matrix.api.verification.SessionVerifiedStatus
import io.element.android.libraries.matrix.api.verification.VerificationFlowState
import io.element.android.libraries.matrix.api.verification.VerificationRequest
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.TestParentNode
import io.element.android.tests.testutils.pressBackKey
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import org.junit.Rule
import org.junit.Test

/** The two nodes: which page a verification stopped over a device of one's own has, and where leaving it leads. */
class OwnDeviceRefusalNodesTest : RobolectricTest() {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    private val resets = mutableListOf<Boolean>()
    private var finished = 0
    private val service: FakeSessionVerificationService = FakeSessionVerificationService(
        initialSessionVerifiedStatus = SessionVerifiedStatus.NotVerified,
        requestDeviceVerificationLambda = {},
        requestUserVerificationLambda = {},
        startSasVerificationLambda = {},
        acceptVerificationRequestLambda = {},
        acknowledgeVerificationRequestLambda = {},
        resetLambda = {
            resets += it
            onReset()
        },
    )

    /** As the service does: its reason goes with its state. */
    private fun onReset(): Unit = runBlocking {
        service.spiralFailure = null
        service.emitVerificationFlowState(VerificationFlowState.Initial)
    }

    @Test
    fun `asking a person - the page, and Done and Back lead to the start again`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { outgoing(anOutgoingUserVerificationRequest()).View(Modifier) }
        for (leave in listOf({ onNodeWithText("Done").performClick() }, { pressBackKey() })) {
            failOverOwnDevice()
            assertThat(isSaid()).isTrue()
            resets.clear()
            leave()
            waitUntil { onAllNodesWithText("Start verification").fetchSemanticsNodes().isNotEmpty() }
            assertThat(isSaid()).isFalse()
            assertThat(resets.toSet()).containsExactly(false)
        }
    }

    @Test
    fun `asking a session of one's own - Element's page`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { outgoing(anOutgoingSessionVerificationRequest()).View(Modifier) }
        failOverOwnDevice()
        assertThat(isSaid()).isFalse()
        onNodeWithText("Verification failed").assertExists()
    }

    @Test
    fun `asked by a person - the page, and Done finishes`() = askedByAPerson { onNodeWithText("Done").performClick() }

    @Test
    fun `asked by a person - the page, and Back finishes`() = askedByAPerson { pressBackKey() }

    private fun askedByAPerson(leave: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        setContent { incoming(anIncomingUserVerificationRequest()).View(Modifier) }
        failOverOwnDevice()
        assertThat(isSaid()).isTrue()
        assertThat(finished).isEqualTo(0)
        leave()
        waitForIdle()
        assertThat(finished).isEqualTo(1)
    }

    @Test
    fun `asked by a session of one's own - Element's page`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { incoming(anIncomingSessionVerificationRequest()).View(Modifier) }
        failOverOwnDevice()
        assertThat(isSaid()).isFalse()
        onNodeWithText("Verification failed").assertExists()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.failOverOwnDevice() {
        waitUntil { onAllNodesWithText("Start verification").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Start verification").performClick()
        waitForIdle()
        service.spiralFailure = SpiralVerificationFailure.OwnDevicesUnconfirmed
        runBlocking { service.emitVerificationFlowState(VerificationFlowState.DidFail) }
        waitUntil { onAllNodesWithText("Done").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.isSaid() =
        onAllNodesWithText("One of your devices isn't verified", substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun outgoing(request: VerificationRequest.Outgoing): Node = SpiralOutgoingVerificationEntryPoint().createNode(
        parentNode = TestParentNode.create { buildContext, plugins ->
            OutgoingVerificationNode(
                buildContext = buildContext,
                plugins = plugins,
                presenterFactory = { verificationRequest, _ -> createOutgoingVerificationPresenter(service, verificationRequest) },
                ownDeviceRefusalPresenter = anOwnDeviceRefusalPresenter(service),
            )
        },
        buildContext = BuildContext.root(null),
        params = OutgoingVerificationEntryPoint.Params(showDeviceVerifiedScreen = true, verificationRequest = request),
        callback = object : OutgoingVerificationEntryPoint.Callback {
            override fun navigateToLearnMoreAboutEncryption() = lambdaError()

            override fun onBack() = lambdaError()

            override fun onDone() = lambdaError()
        },
    )

    private fun incoming(request: VerificationRequest.Incoming): Node = IncomingVerificationNode(
        buildContext = BuildContext.root(null),
        plugins = listOf(
            IncomingVerificationEntryPoint.Params(request),
            object : IncomingVerificationEntryPoint.Callback {
                override fun onDone() {
                    finished++
                }
            },
        ),
        presenterFactory = { verificationRequest, navigator -> TestScope().createPresenter(verificationRequest, navigator, service) },
        ownDeviceRefusalPresenter = anOwnDeviceRefusalPresenter(service),
    )
}
