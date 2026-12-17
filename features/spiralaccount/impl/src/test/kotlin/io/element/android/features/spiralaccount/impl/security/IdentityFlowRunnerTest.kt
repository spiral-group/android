/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralaccount.impl.owner.DeviceOwnerCheck
import io.element.android.features.spiralaccount.impl.owner.IdentityPageOpener
import io.element.android.features.spiralaccount.impl.owner.OwnerCheck
import io.element.android.features.spiralaccount.impl.security.ReturnNonceVectors.NONCE_A
import io.element.android.features.spiralaccount.impl.security.ReturnNonceVectors.NONCE_Z
import io.element.android.features.spiralaccount.impl.security.ReturnNonceVectors.TICKET_A
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AppleLinkResponse
import io.element.android.libraries.agentplatform.api.model.GoogleLinkResponse
import io.element.android.libraries.agentplatform.api.model.PhraseResetResponse
import io.element.android.libraries.agentplatform.api.rest.MeApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** W10 § 8.2's rows for the two identity flows, as A16-A17-A20 § 6.8 commit 1 lists them. */
class IdentityFlowRunnerTest {
    private val lifecycle = MutableStateFlow(Lifecycle.State.RESUMED)
    private val returns = DefaultIdentityPageReturns()
    private val opened = mutableListOf<Pair<String, Boolean>>()
    private var linkRequests = 0
    private val linkEndpoints = mutableListOf<String>()
    private var link: suspend () -> AgentPlatformResult<String> = { AgentPlatformResult.Success("https://id.spiral.md/phrase?ticket=$TICKET_A") }

    /** The `return_nonce` every link answer carries: by default the backend's vector for [TICKET_A]. */
    private var returnNonce = NONCE_A

    @Test
    fun `a passed check, the page, its return - each flow's result`() = runTest {
        for ((flow, result, end) in listOf(
            Triple(IdentityFlow.NewPhrase, "changed", IdentityFlowEnd.Changed),
            Triple(IdentityFlow.AddPhrase, "changed", IdentityFlowEnd.Changed),
            Triple(IdentityFlow.NewPhrase, "cancelled", IdentityFlowEnd.Cancelled),
            Triple(IdentityFlow.AddApple, "linked", IdentityFlowEnd.Linked),
            Triple(IdentityFlow.AddApple, "taken", IdentityFlowEnd.Taken),
            Triple(IdentityFlow.AddApple, "something new", IdentityFlowEnd.Cancelled),
            Triple(IdentityFlow.AddGoogle, "linked", IdentityFlowEnd.Linked),
            Triple(IdentityFlow.AddGoogle, "taken", IdentityFlowEnd.Taken),
            Triple(IdentityFlow.AddGoogle, "cancelled", IdentityFlowEnd.Cancelled),
            Triple(IdentityFlow.AddGoogle, "something new", IdentityFlowEnd.Cancelled),
        )) {
            val run = async { aRunner().run(flow, REASON, ui()) }
            runCurrent()
            lifecycle.value = Lifecycle.State.CREATED
            runCurrent()
            assertThat(returns.offer("spiral://${flow.returnHost}?result=${result.replace(" ", "%20")}&nonce=$NONCE_A")).isTrue()
            lifecycle.value = Lifecycle.State.RESUMED
            assertThat(run.await()).isEqualTo(end)
        }
        // New phrase shares nothing with the browser; Apple and Google share its session on purpose
        assertThat(opened.map { it.second }).containsExactly(true, true, true, false, false, false, false, false, false, false).inOrder()
        // Each flow asks its own endpoint for its link
        assertThat(linkEndpoints).containsExactly(
            "phrase",
            "phrase",
            "phrase",
            "apple",
            "apple",
            "apple",
            "google",
            "google",
            "google",
            "google",
        ).inOrder()
    }

    @Test
    fun `Google's flow ends only by Google's return - Apple's and the phrase's don't end it`() = runTest {
        val run = async { aRunner().run(IdentityFlow.AddGoogle, REASON, ui()) }
        runCurrent()
        assertThat(returns.offer("spiral://apple-linked?result=linked&nonce=$NONCE_A")).isFalse()
        assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")).isFalse()
        assertThat(returns.offer("spiral://google-linked?result=taken&nonce=$NONCE_A")).isTrue()
        assertThat(run.await()).isEqualTo(IdentityFlowEnd.Taken)
        // Over: a late return is nobody's
        assertThat(returns.offer("spiral://google-linked?result=linked&nonce=$NONCE_A")).isFalse()
    }

    @Test
    fun `no screen lock, or a cancelled check, ends before the link is asked for`() = runTest {
        assertThat(aRunner().run(IdentityFlow.NewPhrase, REASON, ui(check = { OwnerCheck.NoDeviceCredential }))).isEqualTo(IdentityFlowEnd.NoDeviceCredential)
        assertThat(aRunner().run(IdentityFlow.AddApple, REASON, ui(check = { OwnerCheck.Cancelled }))).isEqualTo(IdentityFlowEnd.Cancelled)
        assertThat(linkRequests).isEqualTo(0)
        assertThat(opened).isEmpty()
    }

    @Test
    fun `the credential screen stopping the activity during the check doesn't cancel`() = runTest {
        val end = async {
            aRunner().run(IdentityFlow.NewPhrase, REASON, ui(check = {
                // The system's credential screen covers the app, then goes
                lifecycle.value = Lifecycle.State.CREATED
                lifecycle.value = Lifecycle.State.RESUMED
                OwnerCheck.Passed
            }))
        }
        runCurrent()
        assertThat(opened).hasSize(1)
        returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")
        assertThat(end.await()).isEqualTo(IdentityFlowEnd.Changed)
    }

    @Test
    fun `not back in front within 10 s of the check - cancelled, and the page never opens by itself`() = runTest {
        val end = async {
            aRunner().run(IdentityFlow.NewPhrase, REASON, ui(check = {
                lifecycle.value = Lifecycle.State.CREATED
                OwnerCheck.Passed
            }))
        }
        advanceTimeBy(RESUME_AFTER_CHECK_BOUND + 1.milliseconds)
        assertThat(end.await()).isEqualTo(IdentityFlowEnd.Cancelled)
        lifecycle.value = Lifecycle.State.RESUMED
        runCurrent()
        assertThat(linkRequests).isEqualTo(0)
        assertThat(opened).isEmpty()
    }

    @Test
    fun `going to the background while the link is asked for cancels, and the page doesn't open`() = runTest {
        val answer = CompletableDeferred<AgentPlatformResult<String>>()
        link = { answer.await() }
        val end = async { aRunner().run(IdentityFlow.AddApple, REASON, ui()) }
        runCurrent()
        assertThat(linkRequests).isEqualTo(1)
        lifecycle.value = Lifecycle.State.CREATED
        runCurrent()
        assertThat(end.await()).isEqualTo(IdentityFlowEnd.Cancelled)
        answer.complete(AgentPlatformResult.Success("https://id.spiral.md/apple"))
        lifecycle.value = Lifecycle.State.RESUMED
        runCurrent()
        assertThat(opened).isEmpty()
    }

    @Test
    fun `a link that fails, or isn't https, is a failure`() = runTest {
        link = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }
        assertThat(aRunner().run(IdentityFlow.NewPhrase, REASON, ui())).isEqualTo(IdentityFlowEnd.Failed)
        for (url in listOf("http://id.spiral.md/ticket", "spiral://phrase-changed?result=changed", "https:///no-host", "not a url")) {
            link = { AgentPlatformResult.Success(url) }
            assertThat(aRunner().run(IdentityFlow.NewPhrase, REASON, ui())).isEqualTo(IdentityFlowEnd.Failed)
        }
        assertThat(opened).isEmpty()
    }

    @Test
    fun `no browser for the page is a failure`() = runTest {
        assertThat(aRunner().run(IdentityFlow.NewPhrase, REASON, ui(opener = { _, _ -> false }))).isEqualTo(IdentityFlowEnd.Failed)
    }

    @Test
    fun `a tab closed without a result - cancelled 5 s after the app is back, and a later result does nothing`() = runTest {
        val end = async { aRunner().run(IdentityFlow.NewPhrase, REASON, ui()) }
        runCurrent()
        lifecycle.value = Lifecycle.State.CREATED
        runCurrent()
        lifecycle.value = Lifecycle.State.RESUMED
        advanceTimeBy(RETURN_AFTER_RESUME_BOUND - 1.milliseconds)
        assertThat(end.isCompleted).isFalse()
        advanceTimeBy(2.milliseconds)
        assertThat(end.await()).isEqualTo(IdentityFlowEnd.Cancelled)
        assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")).isFalse()
    }

    @Test
    fun `the page open in the background waits as long as it takes`() = runTest {
        val end = async { aRunner().run(IdentityFlow.NewPhrase, REASON, ui()) }
        runCurrent()
        lifecycle.value = Lifecycle.State.CREATED
        advanceTimeBy(30.seconds)
        assertThat(end.isCompleted).isFalse()
        returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")
        assertThat(end.await()).isEqualTo(IdentityFlowEnd.Changed)
    }

    @Test
    fun `a page the app never left for (split screen) ends after the link's 15 minutes`() = runTest {
        val end = async { aRunner().run(IdentityFlow.AddApple, REASON, ui()) }
        runCurrent()
        advanceTimeBy(PAGE_OPEN_BOUND - 1.milliseconds)
        assertThat(end.isCompleted).isFalse()
        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertThat(end.isCompleted).isTrue()
        assertThat(end.await()).isEqualTo(IdentityFlowEnd.Cancelled)
        assertThat(returns.offer("spiral://apple-linked?result=linked&nonce=$NONCE_A")).isFalse()
    }

    @Test
    fun `the other flow's return isn't this flow's`() = runTest {
        val end = async { aRunner().run(IdentityFlow.NewPhrase, REASON, ui()) }
        runCurrent()
        assertThat(returns.offer("spiral://apple-linked?result=linked&nonce=$NONCE_A")).isFalse()
        assertThat(end.isCompleted).isFalse()
        returns.offer("spiral://phrase-changed?result=cancelled&nonce=$NONCE_A")
        assertThat(end.await()).isEqualTo(IdentityFlowEnd.Cancelled)
    }

    @Test
    fun `one flow at a time`() = runTest {
        val runner = aRunner()
        val first = async { runner.run(IdentityFlow.NewPhrase, REASON, ui()) }
        runCurrent()
        assertThat(runner.run(IdentityFlow.AddApple, REASON, ui())).isNull()
        returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")
        assertThat(first.await()).isEqualTo(IdentityFlowEnd.Changed)
        // And the next one starts once it ended
        val second = async { runner.run(IdentityFlow.AddApple, REASON, ui()) }
        runCurrent()
        returns.offer("spiral://apple-linked?result=linked&nonce=$NONCE_A")
        assertThat(second.await()).isEqualTo(IdentityFlowEnd.Linked)
    }

    @Test
    fun `each flow waits for the nonce of its own link answer, not another`() = runTest {
        returnNonce = NONCE_Z
        for ((flow, result, end) in listOf(
            Triple(IdentityFlow.NewPhrase, "changed", IdentityFlowEnd.Changed),
            Triple(IdentityFlow.AddApple, "linked", IdentityFlowEnd.Linked),
            Triple(IdentityFlow.AddGoogle, "linked", IdentityFlowEnd.Linked),
        )) {
            val run = async { aRunner().run(flow, REASON, ui()) }
            runCurrent()
            assertThat(returns.offer("spiral://${flow.returnHost}?result=$result&nonce=$NONCE_A")).isFalse()
            assertThat(run.isCompleted).isFalse()
            assertThat(returns.offer("spiral://${flow.returnHost}?result=$result&nonce=$NONCE_Z")).isTrue()
            assertThat(run.await()).isEqualTo(end)
        }
    }

    @Test
    fun `a return with no nonce or another one leaves the flow open, its own ends it once`() = runTest {
        val run = async { aRunner().run(IdentityFlow.AddGoogle, REASON, ui()) }
        runCurrent()
        for (url in listOf(
            "spiral://google-linked?result=taken",
            "spiral://google-linked?result=linked&nonce=$NONCE_Z",
            "spiral://google-linked?result=linked&nonce=$TICKET_A",
        )) {
            assertThat(returns.offer(url)).isFalse()
            runCurrent()
            assertThat(run.isCompleted).isFalse()
        }
        assertThat(returns.offer("spiral://google-linked?result=linked&nonce=$NONCE_A")).isTrue()
        assertThat(run.await()).isEqualTo(IdentityFlowEnd.Linked)
        // A replay of the same return is nobody's
        assertThat(returns.offer("spiral://google-linked?result=linked&nonce=$NONCE_A")).isFalse()
    }

    @Test
    fun `a cancel without a nonce is ignored, and the flow ends when the person closes the tab`() = runTest {
        val end = async { aRunner().run(IdentityFlow.NewPhrase, REASON, ui()) }
        runCurrent()
        lifecycle.value = Lifecycle.State.CREATED
        runCurrent()
        // A sealed ticket that no longer opens comes back with no nonce
        assertThat(returns.offer("spiral://phrase-changed?result=cancelled")).isFalse()
        runCurrent()
        assertThat(end.isCompleted).isFalse()
        lifecycle.value = Lifecycle.State.RESUMED
        advanceTimeBy(RETURN_AFTER_RESUME_BOUND + 1.milliseconds)
        assertThat(end.await()).isEqualTo(IdentityFlowEnd.Cancelled)
    }

    @Test
    fun `a flow that ended by its bound leaves no nonce behind - the next flow refuses the first one's`() = runTest {
        val runner = aRunner()
        val first = async { runner.run(IdentityFlow.AddGoogle, REASON, ui()) }
        runCurrent()
        advanceTimeBy(PAGE_OPEN_BOUND + 1.milliseconds)
        assertThat(first.await()).isEqualTo(IdentityFlowEnd.Cancelled)
        returnNonce = NONCE_Z
        val second = async { runner.run(IdentityFlow.AddGoogle, REASON, ui()) }
        runCurrent()
        // The first flow's return, late or replayed, is not the second's
        assertThat(returns.offer("spiral://google-linked?result=taken&nonce=$NONCE_A")).isFalse()
        runCurrent()
        assertThat(second.isCompleted).isFalse()
        assertThat(returns.offer("spiral://google-linked?result=linked&nonce=$NONCE_Z")).isTrue()
        assertThat(second.await()).isEqualTo(IdentityFlowEnd.Linked)
    }

    @Test
    fun `a link answer without a return nonce is a failure, and the page doesn't open`() = runTest {
        for (blank in listOf("", " ")) {
            returnNonce = blank
            for (flow in IdentityFlow.entries) {
                assertThat(aRunner().run(flow, REASON, ui())).isEqualTo(IdentityFlowEnd.Failed)
            }
        }
        assertThat(opened).isEmpty()
        assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=")).isFalse()
    }

    private fun ui(
        check: suspend () -> OwnerCheck = { OwnerCheck.Passed },
        opener: IdentityPageOpener = IdentityPageOpener { url, ephemeral ->
            opened += url to ephemeral
            true
        },
    ) = IdentityFlowUi(lifecycle = lifecycle, ownerCheck = DeviceOwnerCheck { check() }, opener = opener)

    private fun TestScope.aRunner() = IdentityFlowRunner(
        client = FakeAgentPlatformClient(
            me = object : MeApi by FakeMeApi() {
                override suspend fun createPhraseReset(): AgentPlatformResult<PhraseResetResponse> {
                    linkRequests++
                    linkEndpoints += "phrase"
                    return when (val answer = link()) {
                        is AgentPlatformResult.Success -> AgentPlatformResult.Success(
                            PhraseResetResponse(expiresAt = Instant.fromEpochSeconds(0), returnNonce = returnNonce, url = answer.value)
                        )
                        is AgentPlatformResult.Failure -> answer
                    }
                }

                override suspend fun createAppleLink(): AgentPlatformResult<AppleLinkResponse> {
                    linkRequests++
                    linkEndpoints += "apple"
                    return when (val answer = link()) {
                        is AgentPlatformResult.Success -> AgentPlatformResult.Success(AppleLinkResponse(returnNonce = returnNonce, url = answer.value))
                        is AgentPlatformResult.Failure -> answer
                    }
                }

                override suspend fun createGoogleLink(): AgentPlatformResult<GoogleLinkResponse> {
                    linkRequests++
                    linkEndpoints += "google"
                    return when (val answer = link()) {
                        is AgentPlatformResult.Success -> AgentPlatformResult.Success(GoogleLinkResponse(returnNonce = returnNonce, url = answer.value))
                        is AgentPlatformResult.Failure -> answer
                    }
                }
            },
        ),
        returns = returns,
    )

    private companion object {
        const val REASON = 42
    }
}
