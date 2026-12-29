/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.spiralcontacts.impl

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.lockscreen.api.LockScreenLockState
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.CompletePhoneRequest
import io.element.android.libraries.agentplatform.api.model.CompletePhoneResponse
import io.element.android.libraries.agentplatform.api.model.PhoneLinkResponse
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.spiralcontacts.api.PhoneLinkState
import io.element.android.libraries.spiralcontacts.test.FakeOwnPhoneNumber
import io.element.android.libraries.spiralcontacts.test.FakePhoneLinkAccounts
import io.element.android.libraries.spiralcontacts.test.aKnownNumber
import io.element.android.libraries.spiralcontacts.test.noNumber
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val CODE = "Zk3aB_-9xKq0LmN1oPq2RsT3uVw4XyZ5aBc6DeF7gHi"
private const val NONCE = "Q2xtKImuvMg2MXo6288fS38BAfc7oakLkkhzTCCv2g8"

class DefaultPhoneLinksTest {
    private val sent = mutableListOf<String>()

    /** The server's answers, in turn; the last one stays. */
    private val answers = mutableListOf(linked())
    private val own = FakeOwnPhoneNumber(noNumber(), refreshResult = {
        state.value = aKnownNumber()
        true
    })
    private val accounts = FakePhoneLinkAccounts()
    private val lock = FakeLockScreenService().apply { setLockState(LockScreenLockState.Unlocked) }

    private fun linked(result: String = "linked"): AgentPlatformResult<CompletePhoneResponse> =
        AgentPlatformResult.Success(CompletePhoneResponse(result = result))

    private fun refused(status: Int, type: String?, retryAfter: Duration? = null): AgentPlatformResult<CompletePhoneResponse> =
        AgentPlatformResult.Failure(AgentPlatformError.Http(status, type?.let { ProblemDetails(type = "/errors/$it", status = status) }, retryAfter))

    private fun offline(): AgentPlatformResult<CompletePhoneResponse> =
        AgentPlatformResult.Failure(AgentPlatformError.Network("SocketTimeoutException", mayHaveBeenSent = true))

    private fun TestScope.phoneLinks(
        createResult: () -> AgentPlatformResult<PhoneLinkResponse> = {
            AgentPlatformResult.Success(PhoneLinkResponse(returnNonce = NONCE, url = "https://id.spiral.md/phone/link?ticket=Hc"))
        },
    ) = DefaultPhoneLinks(
        platform = FakeAgentPlatformClient(
            me = FakeMeApi(
                createPhoneLinkResult = createResult,
                completePhoneResult = { body: CompletePhoneRequest ->
                    sent += body.code
                    if (answers.size > 1) answers.removeAt(0) else answers.first()
                },
            )
        ),
        ownPhoneNumber = own,
        accounts = accounts,
        matrixClient = FakeMatrixClient(sessionId = A_SESSION_ID),
        lockScreenService = lock,
        sessionCoroutineScope = backgroundScope,
    )

    private fun DefaultPhoneLinks.end() = (state.value as? PhoneLinkState.Ended)?.end

    /** Past the fake server's own delay, and before any wait of the app's. */
    private fun TestScope.settle() {
        advanceTimeBy(1.seconds)
        runCurrent()
    }

    @Test
    fun `whose page it is is kept before the page opens`() = runTest {
        assertThat(phoneLinks().start()).isEqualTo("https://id.spiral.md/phone/link?ticket=Hc")
        assertThat(accounts.accountOf(NONCE)).isEqualTo(A_SESSION_ID)
    }

    @Test
    fun `without a page the account's number is read again, as the feature may be off by now`() = runTest {
        own.refreshResult = {
            state.value = OwnPhoneNumberState.Unavailable
            true
        }
        val off = AgentPlatformError.Http(503, ProblemDetails(type = "/errors/phone-link-unavailable", status = 503))
        assertThat(phoneLinks { AgentPlatformResult.Failure(off) }.start()).isNull()
        assertThat(own.state.value).isEqualTo(OwnPhoneNumberState.Unavailable)
        assertThat(accounts.byNonce).isEmpty()
    }

    @Test
    fun `a confirmed number is on the account, and the number itself says so`() = runTest {
        val links = phoneLinks()
        links.finish(CODE)
        assertThat(links.state.value).isEqualTo(PhoneLinkState.Finishing)
        settle()
        assertThat(links.state.value).isEqualTo(PhoneLinkState.Idle)
        assertThat(own.state.value).isEqualTo(aKnownNumber())
        assertThat(sent).containsExactly(CODE)
    }

    @Test
    fun `each refusal is its own end, and is sent once`() = runTest {
        for ((answer, end) in listOf(
            linked("taken") to PhoneLinkEnd.Taken,
            refused(403, "phone-link-other-account") to PhoneLinkEnd.OtherAccount,
            refused(410, "phone-link-expired") to PhoneLinkEnd.Expired,
            refused(429, "too-many-requests", 10.minutes) to PhoneLinkEnd.TooManyTries,
            refused(429, null) to PhoneLinkEnd.TooManyTries,
            refused(403, "phone-not-for-this-account") to PhoneLinkEnd.Failed,
            refused(503, "phone-link-unavailable") to PhoneLinkEnd.Failed,
            refused(422, "invalid-request-body") to PhoneLinkEnd.Failed,
            // The token was refreshed already: a retry could only be refused again
            refused(401, "unauthorized") to PhoneLinkEnd.Expired,
        )) {
            sent.clear()
            answers[0] = answer
            val links = phoneLinks()
            links.finish(CODE)
            advanceTimeBy(1.minutes)
            assertWithMessage("$end").that(links.end()).isEqualTo(end)
            assertThat(sent).hasSize(1)
            links.dismiss()
            assertThat(links.state.value).isEqualTo(PhoneLinkState.Idle)
            // Nothing of it is kept to be sent again
            links.sendAgain()
            settle()
            assertThat(sent).hasSize(1)
        }
    }

    @Test
    fun `a page nobody here asked for is sent as any other, its end goes to whoever sent it, and the number's page says nothing of it`() = runTest {
        for ((answer, end) in listOf(
            refused(403, "phone-link-other-account") to PhoneLinkEnd.OtherAccount,
            linked() to null,
            offline() to PhoneLinkEnd.NotSent,
        )) {
            sent.clear()
            answers[0] = answer
            val links = phoneLinks()
            val states = mutableListOf<PhoneLinkState>()
            val watch = launch { links.state.collect(states::add) }
            val ended = async { links.finishUnasked(CODE) }
            advanceTimeBy(1.minutes)
            assertWithMessage("$end").that(ended.await()).isEqualTo(end)
            assertThat(states).containsExactly(PhoneLinkState.Idle)
            // Nothing of it is there to be sent again from the page
            links.sendAgain()
            settle()
            assertThat(sent).containsExactly(CODE)
            watch.cancel()
        }
        // Added by the server all the same: the number itself says so
        assertThat(own.state.value).isEqualTo(aKnownNumber())
    }

    @Test
    fun `a page nobody here asked for waits for the lock too, is sent once, and is sent though whoever sent it is gone`() = runTest {
        lock.setLockState(LockScreenLockState.Locked)
        val links = phoneLinks()
        val first = launch { links.finishUnasked(CODE) }
        val second = async { links.finishUnasked(CODE) }
        advanceTimeBy(1.minutes)
        assertThat(second.await()).isNull()
        assertThat(sent).isEmpty()
        first.cancel()
        lock.setLockState(LockScreenLockState.Unlocked)
        settle()
        assertThat(sent).containsExactly(CODE)
    }

    @Test
    fun `an answer only a newer server gives is no failure, and the number is read again`() = runTest {
        for (answer in listOf(linked("moved"), AgentPlatformResult.Failure(AgentPlatformError.Decoding("SerializationException")))) {
            answers[0] = answer
            val before = own.refreshes
            val links = phoneLinks()
            links.finish(CODE)
            settle()
            assertThat(links.state.value).isEqualTo(PhoneLinkState.Idle)
            assertThat(own.refreshes).isEqualTo(before + 1)
        }
    }

    @Test
    fun `a lost network keeps the code for the person's retry, and the same code is sent`() = runTest {
        answers[0] = offline()
        val links = phoneLinks()
        links.finish(CODE)
        settle()
        assertThat(links.end()).isEqualTo(PhoneLinkEnd.NotSent)
        answers[0] = linked()
        links.sendAgain()
        assertThat(links.state.value).isEqualTo(PhoneLinkState.Finishing)
        settle()
        assertThat(links.state.value).isEqualTo(PhoneLinkState.Idle)
        assertThat(sent).containsExactly(CODE, CODE)
    }

    @Test
    fun `an added number that can't be read is no success to show, and a retry reads it`() = runTest {
        own.refreshResult = { false }
        val links = phoneLinks()
        links.finish(CODE)
        settle()
        assertThat(links.end()).isEqualTo(PhoneLinkEnd.NotSent)
        own.refreshResult = { true }
        links.sendAgain()
        settle()
        assertThat(links.state.value).isEqualTo(PhoneLinkState.Idle)
    }

    @Test
    fun `a server that can't tell now is asked again with the same code after the time it names, and then the person is`() = runTest {
        answers[0] = refused(503, "service-unavailable", 5.seconds)
        answers += refused(500, "internal")
        answers += linked()
        val links = phoneLinks()
        links.finish(CODE)
        advanceTimeBy(4.seconds)
        assertThat(sent).hasSize(1)
        advanceTimeBy(2.seconds)
        assertThat(sent).hasSize(2)
        advanceTimeBy(6.seconds)
        assertThat(sent).containsExactly(CODE, CODE, CODE)
        assertThat(links.state.value).isEqualTo(PhoneLinkState.Idle)

        sent.clear()
        answers[0] = refused(503, "service-unavailable", 5.seconds)
        links.finish(CODE)
        advanceTimeBy(1.minutes)
        assertThat(sent).hasSize(3)
        assertThat(links.end()).isEqualTo(PhoneLinkEnd.NotSent)
    }

    @Test
    fun `only a wait the person would sit through is waited, and one the server doesn't name is five seconds`() = runTest {
        answers[0] = refused(503, "service-unavailable", 11.seconds)
        val links = phoneLinks()
        links.finish(CODE)
        advanceTimeBy(1.minutes)
        assertThat(sent).hasSize(1)
        assertThat(links.end()).isEqualTo(PhoneLinkEnd.NotSent)
        sent.clear()
        answers[0] = refused(503, "service-unavailable")
        links.sendAgain()
        advanceTimeBy(4_900.milliseconds)
        assertThat(sent).hasSize(1)
        advanceTimeBy(1.seconds)
        assertThat(sent).hasSize(2)
    }

    @Test
    fun `the same link tapped twice is sent once while it is on its way, and another after it`() = runTest {
        val links = phoneLinks()
        links.finish(CODE)
        links.finish(CODE)
        links.finish(CODE.reversed())
        advanceTimeBy(1.minutes)
        assertThat(sent).containsExactly(CODE, CODE.reversed()).inOrder()
        // Later it is asked again, and the server answers the same
        links.finish(CODE)
        settle()
        assertThat(sent).hasSize(3)
        assertThat(links.state.value).isEqualTo(PhoneLinkState.Idle)
    }

    @Test
    fun `nothing is sent while the app is locked, or before it is known not to be`() = runTest {
        lock.isLockStateKnown.value = false
        val links = phoneLinks()
        links.finish(CODE)
        advanceTimeBy(1.minutes)
        assertThat(sent).isEmpty()
        lock.setLockState(LockScreenLockState.Locked)
        lock.isLockStateKnown.value = true
        advanceTimeBy(1.minutes)
        assertThat(sent).isEmpty()
        assertThat(links.state.value).isEqualTo(PhoneLinkState.Finishing)
        lock.setLockState(LockScreenLockState.Unlocked)
        settle()
        assertThat(sent).containsExactly(CODE)
        assertThat(links.state.value).isEqualTo(PhoneLinkState.Idle)
    }

    @Test
    fun `the log says how it went, and neither the code, the nonce nor the page`() = runTest {
        val lines = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                lines += "$tag $message ${t?.stackTraceToString().orEmpty()}"
            }
        }
        Timber.plant(tree)
        try {
            answers[0] = refused(403, "phone-link-other-account")
            val links = phoneLinks()
            links.start()
            links.finish(CODE)
            settle()
        } finally {
            Timber.uproot(tree)
        }
        assertThat(lines).isNotEmpty()
        assertThat(lines.filter { CODE in it || NONCE in it || "ticket" in it }).isEmpty()
    }
}
