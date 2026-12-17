/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.verification

import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.verifysession.api.SasEmojiNames
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.VerificationRepository
import io.element.android.libraries.agents.api.model.AgentVerification
import io.element.android.libraries.agents.api.model.AgentVerificationState
import io.element.android.libraries.agents.api.model.SasEmoji
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.A_VERIFICATION_ID
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.agents.test.anAgentVerification
import io.element.android.tests.testutils.test
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class VerificationPresenterTest {
    private val store = FakeAgentsStore()
    private val seven = listOf("Dog", "Cat", "Lion", "Horse", "Unicorn", "Pig", "Spanner")
        .map { SasEmoji(glyph = "g-$it", name = it) }
        .toImmutableList()

    /** What the server holds; each read answers it. */
    private var verification: AgentVerification = anAgentVerification(state = AgentVerificationState.Review(seven))
    private var fetchResult: () -> AgentsResult<AgentVerification> = { AgentsResult.Success(verification) }
    private var fetchGate: CompletableDeferred<Unit>? = null
    private var fetches = 0
    private val confirms = mutableListOf<VerificationId>()
    private val rejects = mutableListOf<VerificationId>()
    private var decideGate: CompletableDeferred<Unit>? = null
    private var confirmResult: () -> AgentsResult<AgentVerification> = {
        AgentsResult.Success(verification.copy(state = AgentVerificationState.AwaitingRemoteDone))
    }
    private var rejectResult: () -> AgentsResult<AgentVerification> = {
        AgentsResult.Success(verification.copy(state = AgentVerificationState.Cancelled("m.user")))
    }
    private val repository = object : VerificationRepository {
        override suspend fun fetch(id: VerificationId): AgentsResult<AgentVerification> {
            assertThat(id).isEqualTo(A_VERIFICATION_ID)
            fetches++
            fetchGate?.await()
            return fetchResult()
        }

        override suspend fun confirm(id: VerificationId): AgentsResult<AgentVerification> {
            confirms += id
            decideGate?.await()
            return confirmResult()
        }

        override suspend fun reject(id: VerificationId): AgentsResult<AgentVerification> {
            rejects += id
            decideGate?.await()
            return rejectResult()
        }
    }

    @Test
    fun `the page is read on opening, and nothing can be decided before it is`() = runTest {
        fetchGate = CompletableDeferred()
        createPresenter().testPage {
            val loading = awaitLast()
            assertThat(loading.step).isEqualTo(VerificationStep.Loading)
            assertThat(loading.requester).isNull()
            loading.eventSink(VerificationEvent.Confirm)
            loading.eventSink(VerificationEvent.Reject)
            fetchGate!!.complete(Unit)
            val review = awaitLast()
            val emojis = (review.step as VerificationStep.Review).emojis
            assertThat(emojis.map { it.glyph }).containsExactlyElementsIn(seven.map { it.glyph }).inOrder()
            // The app's own names by the SAS table's place: Dog is 0, Spanner 34
            assertThat(emojis.first().nameRes).isEqualTo(NAME_BASE)
            assertThat(emojis.last().nameRes).isEqualTo(NAME_BASE + 34)
            assertThat(review.requester).isEqualTo(VerificationRequester("@bob:spiral.md", "DEVICE"))
            assertThat(confirms + rejects).isEmpty()
            assertThat(fetches).isEqualTo(1)
        }
    }

    @Test
    fun `They match is sent once for any number of taps, and only the server's answer closes the page`() = runTest {
        decideGate = CompletableDeferred()
        createPresenter().testPage {
            val review = awaitLast()
            repeat(3) { review.eventSink(VerificationEvent.Confirm) }
            val confirming = awaitLast()
            assertThat(confirming.step).isInstanceOf(VerificationStep.Confirming::class.java)
            confirming.eventSink(VerificationEvent.Confirm)
            confirming.eventSink(VerificationEvent.Reject)
            confirming.eventSink(VerificationEvent.Refresh)
            assertThat(confirming.isClosed).isFalse()
            decideGate!!.complete(Unit)
            val answered = awaitLast()
            // The server took the owner's part; the other side still has to: never «Verified» before it says so
            assertThat(answered.step).isEqualTo(VerificationStep.AwaitingRemote)
            assertThat(answered.isClosed).isTrue()
            assertThat(confirms).containsExactly(A_VERIFICATION_ID)
            assertThat(rejects).isEmpty()
            assertThat(fetches).isEqualTo(1)
            assertThat(store.reread).contains(AgentsResource.NeedsAction)
        }
    }

    @Test
    fun `a confirm that failed is not taken - the same emojis come back with an alert, and nothing says verified`() = runTest {
        confirmResult = { AgentsResult.Failure(AgentsError.Transport) }
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Confirm)
            val failed = awaitLast()
            assertThat(failed.step).isEqualTo(VerificationStep.Review(stepEmojis(failed)))
            assertThat(failed.alert).isEqualTo(VerificationAlert.ConfirmFailed)
            assertThat(failed.isClosed).isFalse()
            // Nothing is sent again by itself, nor while the alert is up
            failed.eventSink(VerificationEvent.Confirm)
            assertThat(confirms).hasSize(1)
            // Whether it was taken is the server's to say: read once the person has read the alert
            failed.eventSink(VerificationEvent.ClearAlert)
            assertThat(awaitLast().step).isInstanceOf(VerificationStep.Review::class.java)
            assertThat(fetches).isEqualTo(2)
            confirmResult = { AgentsResult.Success(verification.copy(state = AgentVerificationState.Confirmed)) }
            awaitLast().eventSink(VerificationEvent.Confirm)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.Confirmed)
            assertThat(confirms).hasSize(2)
        }
    }

    @Test
    fun `a 409 on They match is not taken for cancelled - the server is read and says what it is`() = runTest {
        confirmResult = {
            verification = verification.copy(state = AgentVerificationState.AwaitingRemoteDone)
            AgentsResult.Failure(AgentsError.Conflict)
        }
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Confirm)
            val read = awaitLast()
            assertThat(read.step).isEqualTo(VerificationStep.AwaitingRemote)
            assertThat(read.alert).isNull()
            assertThat(fetches).isEqualTo(2)
            assertThat(confirms).hasSize(1)
        }
    }

    @Test
    fun `a 409 on They don't match reads the server, which may say it was cancelled with a code`() = runTest {
        rejectResult = {
            verification = verification.copy(state = AgentVerificationState.Cancelled("m.timeout"))
            AgentsResult.Failure(AgentsError.Conflict)
        }
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Reject)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.Cancelled(hasCode = true))
            assertThat(fetches).isEqualTo(2)
        }
    }

    @Test
    fun `a 404 on either decision is cancelled, by nobody it can name`() = runTest {
        confirmResult = { AgentsResult.Failure(AgentsError.NotFound) }
        rejectResult = { AgentsResult.Failure(AgentsError.NotFound) }
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Confirm)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.Cancelled(hasCode = false))
        }
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Reject)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.Cancelled(hasCode = false))
        }
        assertThat(confirms + rejects).hasSize(2)
    }

    @Test
    fun `two devices - the one that taps second is shown the server's state, not a cancel`() = runTest {
        // The other device: a session of its own
        val otherDevice = VerificationDecider(repository, store, sessionCoroutineScope = backgroundScope)
        createPresenter().testPage {
            val review = awaitLast()
            confirmResult = {
                verification = verification.copy(state = AgentVerificationState.AwaitingRemoteDone)
                AgentsResult.Success(verification)
            }
            otherDevice.decide(A_VERIFICATION_ID, AN_AGENT_ID, VerificationChoice.Confirm)!!.await()
            confirmResult = { AgentsResult.Failure(AgentsError.Conflict) }
            review.eventSink(VerificationEvent.Confirm)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.AwaitingRemote)
        }
        assertThat(confirms).hasSize(2)
    }

    @Test
    fun `a confirm that timed out but was taken shows the server's state once the alert is read, and no loop`() = runTest {
        confirmResult = {
            verification = verification.copy(state = AgentVerificationState.AwaitingRemoteDone)
            AgentsResult.Failure(AgentsError.Transport)
        }
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Confirm)
            val alerted = awaitLast()
            assertThat(alerted.alert).isEqualTo(VerificationAlert.ConfirmFailed)
            alerted.eventSink(VerificationEvent.ClearAlert)
            val read = awaitLast()
            assertThat(read.step).isEqualTo(VerificationStep.AwaitingRemote)
            read.eventSink(VerificationEvent.Confirm)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.AwaitingRemote)
            assertThat(confirms).hasSize(1)
            assertThat(fetches).isEqualTo(2)
        }
    }

    @Test
    fun `a 422 because it moved on is said, then the server's state is shown, not the same emojis again`() = runTest {
        confirmResult = {
            verification = verification.copy(state = AgentVerificationState.Confirmed)
            AgentsResult.Failure(AgentsError.Validation)
        }
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Confirm)
            awaitLast().eventSink(VerificationEvent.ClearAlert)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.Confirmed)
            assertThat(confirms).hasSize(1)
        }
    }

    @Test
    fun `the emojis can be read again by a pull`() = runTest {
        createPresenter().testPage {
            val review = awaitLast()
            verification = verification.copy(state = AgentVerificationState.Cancelled("m.user"))
            review.eventSink(VerificationEvent.Refresh)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.Cancelled(hasCode = true))
            assertThat(fetches).isEqualTo(2)
        }
    }

    @Test
    fun `They don't match is sent once, and the server's cancel closes the page as rejected`() = runTest {
        decideGate = CompletableDeferred()
        createPresenter().testPage {
            val review = awaitLast()
            review.eventSink(VerificationEvent.Reject)
            review.eventSink(VerificationEvent.Reject)
            review.eventSink(VerificationEvent.Confirm)
            assertThat(awaitLast().step).isInstanceOf(VerificationStep.Rejecting::class.java)
            decideGate!!.complete(Unit)
            val answered = awaitLast()
            assertThat(answered.step).isEqualTo(VerificationStep.Rejected)
            assertThat(answered.isClosed).isTrue()
            assertThat(rejects).containsExactly(A_VERIFICATION_ID)
            assertThat(confirms).isEmpty()
        }
    }

    @Test
    fun `a reject that failed brings the emojis back with an alert`() = runTest {
        rejectResult = { AgentsResult.Failure(AgentsError.Server(500)) }
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Reject)
            val failed = awaitLast()
            assertThat(failed.step).isInstanceOf(VerificationStep.Review::class.java)
            assertThat(failed.alert).isEqualTo(VerificationAlert.RejectFailed)
        }
    }

    @Test
    fun `a read that failed shows an error with Retry, never a page that says all is well, and Retry reads again`() = runTest {
        fetchResult = { AgentsResult.Failure(AgentsError.Transport) }
        createPresenter().testPage {
            val failed = awaitLast()
            assertThat(failed.step).isEqualTo(VerificationStep.Failed)
            failed.eventSink(VerificationEvent.Confirm)
            fetchResult = { AgentsResult.Success(verification) }
            failed.eventSink(VerificationEvent.Refresh)
            assertThat(awaitLast().step).isInstanceOf(VerificationStep.Review::class.java)
            assertThat(fetches).isEqualTo(2)
            assertThat(confirms).isEmpty()
        }
    }

    @Test
    fun `a verification the server doesn't have is cancelled, by nobody it can name`() = runTest {
        fetchResult = { AgentsResult.Failure(AgentsError.NotFound) }
        createPresenter().testPage {
            assertThat(awaitLast().step).isEqualTo(VerificationStep.Cancelled(hasCode = false))
        }
    }

    @Test
    fun `a state newer than this build is no comparison`() = runTest {
        verification = anAgentVerification(state = AgentVerificationState.Unknown)
        createPresenter().testPage {
            val state = awaitLast()
            assertThat(state.step).isEqualTo(VerificationStep.Failed)
            state.eventSink(VerificationEvent.Confirm)
            assertThat(confirms).isEmpty()
        }
    }

    @Test
    fun `until the stream comes, it is read only on opening, Retry and a pull`() = runTest {
        verification = anAgentVerification(state = AgentVerificationState.Waiting)
        createPresenter().testPage {
            val waiting = awaitLast()
            assertThat(waiting.step).isEqualTo(VerificationStep.Waiting)
            advanceTimeBy(10.minutes)
            assertThat(fetches).isEqualTo(1)
            fetchGate = CompletableDeferred()
            verification = anAgentVerification(state = AgentVerificationState.Review(seven))
            waiting.eventSink(VerificationEvent.Refresh)
            val refreshing = awaitLast()
            // The page stays as it was while it is read again, the pull's spinner on it
            assertThat(refreshing.step).isEqualTo(VerificationStep.Waiting)
            assertThat(refreshing.isRefreshing).isTrue()
            refreshing.eventSink(VerificationEvent.Refresh)
            fetchGate!!.complete(Unit)
            assertThat(awaitLast().step).isInstanceOf(VerificationStep.Review::class.java)
            assertThat(fetches).isEqualTo(2)
        }
    }

    @Test
    fun `a finished verification is not read again`() = runTest {
        verification = anAgentVerification(state = AgentVerificationState.Confirmed)
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Refresh)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.Confirmed)
            assertThat(fetches).isEqualTo(1)
        }
    }

    @Test
    fun `a page opened while its decision is on its way takes no tap, and then reads what became of it`() = runTest {
        decideGate = CompletableDeferred()
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        createPresenter().testPage {
            awaitLast().eventSink(VerificationEvent.Confirm)
            assertThat(awaitLast().step).isInstanceOf(VerificationStep.Confirming::class.java)
        }
        // The page was left; the request wasn't
        createPresenter().testPage {
            val reopened = awaitLast()
            assertThat(reopened.step).isInstanceOf(VerificationStep.Confirming::class.java)
            reopened.eventSink(VerificationEvent.Confirm)
            reopened.eventSink(VerificationEvent.Reject)
            verification = verification.copy(state = AgentVerificationState.AwaitingRemoteDone)
            decideGate!!.complete(Unit)
            assertThat(awaitLast().step).isEqualTo(VerificationStep.AwaitingRemote)
            assertThat(fetches).isEqualTo(3)
        }
        assertThat(confirms).containsExactly(A_VERIFICATION_ID)
        assertThat(rejects).isEmpty()
        assertThat(store.reread).containsAtLeast(AgentsResource.NeedsAction, AgentsResource.Agent(AN_AGENT_ID))
    }

    private fun stepEmojis(state: VerificationState) = (state.step as VerificationStep.Review).emojis

    /** The session's: one for every page of a test, as for every page of a session. */
    private var decider: VerificationDecider? = null

    private fun TestScope.createPresenter() = VerificationPresenter(
        id = A_VERIFICATION_ID,
        repository = repository,
        decider = decider ?: VerificationDecider(repository, store, sessionCoroutineScope = backgroundScope).also { decider = it },
        emojiNames = SasEmojiNames { NAME_BASE + it },
    )

    private var last: VerificationState? = null

    private suspend fun VerificationPresenter.testPage(block: suspend TurbineTestContext<VerificationState>.() -> Unit) {
        last = null
        test {
            try {
                block()
            } finally {
                fetchGate?.complete(Unit)
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TurbineTestContext<VerificationState>.awaitLast(): VerificationState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }
}

private const val NAME_BASE = 1000
