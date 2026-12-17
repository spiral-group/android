/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import androidx.compose.runtime.withCompositionLocal
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.Event
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.test.FakeSessionEnterpriseService
import io.element.android.features.spiralaccount.impl.owner.DeviceOwnerCheck
import io.element.android.features.spiralaccount.impl.owner.DeviceOwnerCheckProvider
import io.element.android.features.spiralaccount.impl.owner.IdentityPageOpener
import io.element.android.features.spiralaccount.impl.owner.IdentityPageOpenerProvider
import io.element.android.features.spiralaccount.impl.owner.OwnerCheck
import io.element.android.features.spiralaccount.impl.security.ReturnNonceVectors.NONCE_A
import io.element.android.features.spiralaccount.impl.security.ReturnNonceVectors.NONCE_Z
import io.element.android.features.spiralaccount.impl.security.ReturnNonceVectors.TICKET_A
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AppleLinkResponse
import io.element.android.libraries.agentplatform.api.model.GoogleLinkResponse
import io.element.android.libraries.agentplatform.api.model.PhraseResetResponse
import io.element.android.libraries.agentplatform.api.model.SignInMethodsResponse
import io.element.android.libraries.agentplatform.api.rest.MeApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.indicator.test.FakeIndicatorService
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.account.SignInMethods
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** W10 § 8.2 with Google's row (google-sign-in § 7): Google starts at once, and its snackbar waits for the re-read. */
class SecurityPresenterTest {
    private val returns = DefaultIdentityPageReturns()
    private val opened = mutableListOf<String>()
    private val snackbars = SnackbarDispatcher()
    private var reads = 0
    private var stallingRead: CompletableDeferred<Unit>? = null
    private var pendingFirstRead: CompletableDeferred<Unit>? = null
    private var failingRead = false
    private var failingPhraseReset = false
    private var pendingPhraseReset: CompletableDeferred<Unit>? = null
    private var phraseResets = 0
    private var answer = SignInMethodsResponse(phrase = true, apple = false, appleAvailable = true, google = false, googleAvailable = true)
    private val lifecycleOwner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    @Test
    fun `Add Sign in with Google starts at once, with no dialog, and reads the methods again after`() = runTest {
        val presenter = createSecurityPresenter()
        presentedFlow(presenter).test {
            val initial = consumeItemsUntilPredicate { it.methods.googleRow != null }.last()
            assertThat(initial.methods.googleRow).isEqualTo(SignInMethods.ProviderRow.Add)
            assertThat(reads).isEqualTo(1)
            initial.eventSink(SecurityEvent.Start(IdentityFlow.AddGoogle))
            val open = consumeItemsUntilPredicate { it.isFlowOpen }.last()
            assertThat(open.confirming).isNull()
            // Not until idle: the page's 15-minute bound would end the flow
            runCurrent()
            assertThat(opened).containsExactly("https://id.spiral.md/google?ticket=$TICKET_A")
            answer = answer.copy(google = true)
            assertThat(returns.offer("spiral://google-linked?result=linked&nonce=$NONCE_A")).isTrue()
            val done = consumeItemsUntilPredicate { !it.isFlowOpen && it.methods.googleRow == SignInMethods.ProviderRow.Linked }.last()
            advanceUntilIdle()
            assertThat(reads).isEqualTo(2)
            assertThat(done.confirming).isNull()
            assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_settings_google_linked)
        }
    }

    @Test
    fun `a forged «linked» while Google's flow is open says nothing, as the re-read finds Google not linked`() = runTest {
        val presenter = createSecurityPresenter()
        presentedFlow(presenter).test {
            consumeItemsUntilPredicate { it.methods.googleRow != null }.last().eventSink(SecurityEvent.Start(IdentityFlow.AddGoogle))
            consumeItemsUntilPredicate { it.isFlowOpen }
            runCurrent()
            assertThat(returns.offer("spiral://google-linked?result=linked&nonce=$NONCE_A")).isTrue()
            consumeItemsUntilPredicate { !it.isFlowOpen }
            advanceUntilIdle()
            assertThat(reads).isEqualTo(2)
            assertThat(snackbars.snackbarMessage.first()).isNull()
        }
    }

    @Test
    fun `G6 - a forged «taken» while Google's flow is open on an unlinked account changes nothing, and says nothing`() = runTest {
        val presenter = createSecurityPresenter()
        presentedFlow(presenter).test {
            consumeItemsUntilPredicate { it.methods.googleRow != null }.last().eventSink(SecurityEvent.Start(IdentityFlow.AddGoogle))
            consumeItemsUntilPredicate { it.isFlowOpen }
            runCurrent()
            // Any app can send these; neither carries the flow's nonce
            assertThat(returns.offer("spiral://google-linked?result=taken")).isFalse()
            assertThat(returns.offer("spiral://google-linked?result=taken&nonce=$NONCE_Z")).isFalse()
            runCurrent()
            expectNoEvents()
            assertThat(reads).isEqualTo(1)
            assertThat(snackbars.snackbarMessage.first()).isNull()
            // The page's own cancel ends it, with nothing to say
            assertThat(returns.offer("spiral://google-linked?result=cancelled&nonce=$NONCE_A")).isTrue()
            val done = consumeItemsUntilPredicate { !it.isFlowOpen }.last()
            advanceUntilIdle()
            assertThat(reads).isEqualTo(2)
            assertThat(done.methods.googleRow).isEqualTo(SignInMethods.ProviderRow.Add)
            assertThat(snackbars.snackbarMessage.first()).isNull()
        }
    }

    @Test
    fun `a changed phrase is said at once, while the re-read is still on its way`() = runTest {
        stallingRead = CompletableDeferred()
        val presenter = createSecurityPresenter()
        presentedFlow(presenter).test {
            consumeItemsUntilPredicate { it.methods.googleRow != null }.last().eventSink(SecurityEvent.Start(IdentityFlow.NewPhrase))
            consumeItemsUntilPredicate { it.confirming == IdentityFlow.NewPhrase }.last().eventSink(SecurityEvent.Continue)
            consumeItemsUntilPredicate { it.isFlowOpen }
            runCurrent()
            assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")).isTrue()
            consumeItemsUntilPredicate { !it.isFlowOpen }
            runCurrent()
            // The read hangs, and the words are there already
            assertThat(reads).isEqualTo(2)
            assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_settings_new_phrase_done)
            stallingRead?.complete(Unit)
            advanceUntilIdle()
        }
    }

    /** «Couldn't start…» only when the page's link can't be had (operator 2026-12-07, «Як в Apple і Google»; iOS `NewPhrasePresenter.failed`). */
    @Test
    fun `a phrase flow whose link can't be had says it couldn't start, for a change and for an add`() = runTest {
        failingPhraseReset = true
        val presenter = createSecurityPresenter()
        presentedFlow(presenter).test {
            var ready = consumeItemsUntilPredicate { it.methods.googleRow != null }.last()
            for ((flow, words) in listOf(
                IdentityFlow.NewPhrase to SpiralStrings.screen_settings_new_phrase_failed,
                IdentityFlow.AddPhrase to SpiralStrings.screen_settings_add_phrase_failed,
            )) {
                ready.eventSink(SecurityEvent.Start(flow))
                consumeItemsUntilPredicate { it.confirming == flow }.last().eventSink(SecurityEvent.Continue)
                consumeItemsUntilPredicate { it.isFlowOpen }
                ready = consumeItemsUntilPredicate { !it.isFlowOpen }.last()
                advanceUntilIdle()
                assertThat(opened).isEmpty()
                assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(words)
                snackbars.clear()
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * The stop rule (iOS lane BU round 5): an account switch, sign-out, Add account or clearing the cache take the signed-in screens away, and
     * Security's flow goes with its screen: its page's return no longer counts, and nothing more is asked or said.
     */
    @Test
    fun `a phrase flow whose screen goes while its page is open asks nothing more and says nothing`() = runTest {
        val presenter = createSecurityPresenter()
        presentedFlow(presenter).test {
            consumeItemsUntilPredicate { it.methods.googleRow != null }.last().eventSink(SecurityEvent.Start(IdentityFlow.NewPhrase))
            consumeItemsUntilPredicate { it.confirming == IdentityFlow.NewPhrase }.last().eventSink(SecurityEvent.Continue)
            consumeItemsUntilPredicate { it.isFlowOpen }
            runCurrent()
            assertThat(opened).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")).isFalse()
        advanceUntilIdle()
        assertThat(reads).isEqualTo(1)
        assertThat(snackbars.snackbarMessage.first()).isNull()
    }

    @Test
    fun `a phrase flow whose screen goes while its link is asked for never opens the page and says nothing`() = runTest {
        pendingPhraseReset = CompletableDeferred()
        val presenter = createSecurityPresenter()
        presentedFlow(presenter).test {
            consumeItemsUntilPredicate { it.methods.googleRow != null }.last().eventSink(SecurityEvent.Start(IdentityFlow.AddPhrase))
            consumeItemsUntilPredicate { it.confirming == IdentityFlow.AddPhrase }.last().eventSink(SecurityEvent.Continue)
            consumeItemsUntilPredicate { it.isFlowOpen }
            runCurrent()
            assertThat(phraseResets).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
        pendingPhraseReset?.complete(Unit)
        advanceUntilIdle()
        assertThat(opened).isEmpty()
        assertThat(reads).isEqualTo(1)
        assertThat(snackbars.snackbarMessage.first()).isNull()
    }

    /** After the page, a phrase flow is silent (operator 2026-12-07, choice b): a cancel on the page and a closed tab both end with nothing said. */
    @Test
    fun `a phrase flow whose page returns cancelled ends with no words`() = runTest {
        val presenter = createSecurityPresenter()
        presentedFlow(presenter).test {
            var ready = consumeItemsUntilPredicate { it.methods.googleRow != null }.last()
            for (flow in listOf(IdentityFlow.NewPhrase, IdentityFlow.AddPhrase)) {
                ready.eventSink(SecurityEvent.Start(flow))
                consumeItemsUntilPredicate { it.confirming == flow }.last().eventSink(SecurityEvent.Continue)
                consumeItemsUntilPredicate { it.isFlowOpen }
                runCurrent()
                assertThat(returns.offer("spiral://phrase-changed?result=cancelled&nonce=$NONCE_A")).isTrue()
                ready = consumeItemsUntilPredicate { !it.isFlowOpen }.last()
                advanceUntilIdle()
                assertThat(snackbars.snackbarMessage.first()).isNull()
            }
            assertThat(opened).hasSize(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a phrase flow whose tab was closed runs out its five seconds with no words`() = runTest {
        val presenter = createSecurityPresenter()
        presentedFlow(presenter).test {
            var ready = consumeItemsUntilPredicate { it.methods.googleRow != null }.last()
            for (flow in listOf(IdentityFlow.NewPhrase, IdentityFlow.AddPhrase)) {
                ready.eventSink(SecurityEvent.Start(flow))
                consumeItemsUntilPredicate { it.confirming == flow }.last().eventSink(SecurityEvent.Continue)
                consumeItemsUntilPredicate { it.isFlowOpen }
                runCurrent()
                // The page took the app away, and the person came back without a return
                lifecycleOwner.lifecycle.currentState = Lifecycle.State.CREATED
                runCurrent()
                lifecycleOwner.lifecycle.currentState = Lifecycle.State.RESUMED
                runCurrent()
                advanceTimeBy(RETURN_AFTER_RESUME_BOUND - 1.milliseconds)
                // Still open a millisecond before the five seconds: only that branch, not the page's 15 minutes, can end it
                expectNoEvents()
                assertThat(snackbars.snackbarMessage.first()).isNull()
                advanceTimeBy(2.milliseconds)
                // Not a suspending wait: it would let the virtual clock run on to the page's 15 minutes
                ready = expectMostRecentItem()
                assertThat(ready.isFlowOpen).isFalse()
                advanceUntilIdle()
                assertThat(snackbars.snackbarMessage.first()).isNull()
            }
            assertThat(opened).hasSize(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** An account known to have no phrase isn't told that its phrase opens it (the honest footer, iOS 64bdc94e8). */
    @Test
    fun `the footer of an account without a phrase names its ways in`() = runTest {
        answer = answer.copy(phrase = false, apple = true)
        presentedFlow(createSecurityPresenter()).test {
            val loaded = consumeItemsUntilPredicate { it.methods.phrase == false }.last()
            assertThat(loaded.signInFooter).isEqualTo(SpiralStrings.screen_security_sign_in_footer_no_phrase)
        }
    }

    @Test
    fun `the footer of an account with a phrase names the phrase`() = runTest {
        presentedFlow(createSecurityPresenter()).test {
            val loaded = consumeItemsUntilPredicate { it.methods.phrase == true }.last()
            assertThat(loaded.signInFooter).isEqualTo(SpiralStrings.screen_security_sign_in_footer)
        }
    }

    /** While the read is on its way the footer keeps today's text: never «no phrase» on a guess. */
    @Test
    fun `the footer keeps today's text while the read is on its way`() = runTest {
        answer = answer.copy(phrase = false, apple = true)
        pendingFirstRead = CompletableDeferred()
        presentedFlow(createSecurityPresenter()).test {
            val pending = awaitItem()
            runCurrent()
            assertThat(reads).isEqualTo(1)
            assertThat(pending.methods).isEqualTo(SignInMethods.Unknown)
            assertThat(pending.signInFooter).isEqualTo(SpiralStrings.screen_security_sign_in_footer)
            pendingFirstRead?.complete(Unit)
            val answered = consumeItemsUntilPredicate { it.methods.phrase == false }.last()
            assertThat(answered.signInFooter).isEqualTo(SpiralStrings.screen_security_sign_in_footer_no_phrase)
        }
    }

    /** A failed read is not «no phrase». */
    @Test
    fun `the footer keeps today's text after a failed read`() = runTest {
        failingRead = true
        presentedFlow(createSecurityPresenter()).test {
            val first = awaitItem()
            advanceUntilIdle()
            assertThat(reads).isEqualTo(1)
            val failed = cancelAndConsumeRemainingEvents().mapNotNull { (it as? Event.Item)?.value }.lastOrNull() ?: first
            assertThat(failed.methods).isEqualTo(SignInMethods.Unknown)
            assertThat(failed.signInFooter).isEqualTo(SpiralStrings.screen_security_sign_in_footer)
        }
    }

    /** The presenter on a resumed screen. */
    private fun presentedFlow(presenter: SecurityPresenter) = moleculeFlow(RecompositionMode.Immediate) {
        withCompositionLocal(LocalLifecycleOwner provides lifecycleOwner) { presenter.present() }
    }

    private fun TestScope.createSecurityPresenter(): SecurityPresenter {
        val client = FakeAgentPlatformClient(
            me = object : MeApi by FakeMeApi() {
                override suspend fun getSignInMethods(): AgentPlatformResult<SignInMethodsResponse> {
                    reads++
                    if (reads == 1) pendingFirstRead?.await()
                    if (reads > 1) stallingRead?.await()
                    if (failingRead) return AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
                    return AgentPlatformResult.Success(answer)
                }

                override suspend fun createPhraseReset(): AgentPlatformResult<PhraseResetResponse> {
                    phraseResets++
                    pendingPhraseReset?.await()
                    if (failingPhraseReset) return AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
                    return AgentPlatformResult.Success(
                        PhraseResetResponse(
                            expiresAt = Instant.fromEpochSeconds(0),
                            returnNonce = NONCE_A,
                            url = "https://id.spiral.md/phrase?ticket=$TICKET_A",
                        )
                    )
                }

                override suspend fun createGoogleLink() = AgentPlatformResult.Success(
                    GoogleLinkResponse(returnNonce = NONCE_A, url = "https://id.spiral.md/google?ticket=$TICKET_A")
                )

                override suspend fun createAppleLink() = AgentPlatformResult.Success(
                    AppleLinkResponse(returnNonce = NONCE_A, url = "https://id.spiral.md/apple?ticket=$TICKET_A")
                )
            },
        )
        return SecurityPresenter(
            store = SignInMethodsStore(client, NoCache, backgroundScope),
            runner = IdentityFlowRunner(client, returns),
            ownerCheckProvider = DeviceOwnerCheckProvider { DeviceOwnerCheck { OwnerCheck.Passed } },
            openerProvider = IdentityPageOpenerProvider {
                IdentityPageOpener { url, _ ->
                    opened += url
                    true
                }
            },
            matrixClient = FakeMatrixClient(accountManagementUrlResult = { Result.success(null) }),
            sessionVerificationService = FakeSessionVerificationService(),
            indicatorService = FakeIndicatorService(),
            sessionEnterpriseService = FakeSessionEnterpriseService(),
            snackbarDispatcher = snackbars,
        )
    }

    private object NoCache : SignInMethodsCache {
        override suspend fun read(): SignInMethods? = null

        override suspend fun write(methods: SignInMethods) = Unit
    }
}
