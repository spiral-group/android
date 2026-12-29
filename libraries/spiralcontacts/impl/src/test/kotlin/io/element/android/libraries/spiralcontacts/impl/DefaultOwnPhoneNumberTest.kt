/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.LookupStatus
import io.element.android.libraries.agentplatform.api.model.PhoneResponse
import io.element.android.libraries.agentplatform.api.model.PhoneView
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.contacts.FakeSpiralPhoneLookupRules
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.MatchRefresh
import io.element.android.libraries.spiralcontacts.api.OwnNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.libraries.spiralcontacts.test.FakeContactMatcher
import io.element.android.libraries.spiralcontacts.test.FakePhoneLookupClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultOwnPhoneNumberTest {
    private class Memory(var kept: OwnPhoneNumberState? = null) : OwnPhoneNumberMemory {
        override suspend fun read() = kept

        var onWrite: () -> Unit = {}

        override suspend fun write(state: OwnPhoneNumberState) {
            onWrite()
            kept = state
        }
    }

    private val lookupClient = FakePhoneLookupClient()
    private val memory = Memory()
    private val matcher = FakeContactMatcher()
    private var failure: PhoneLookupFailure? = null
    private var refusal: PhoneLookupFailure? = null
    private val number = OwnNumber("+380 ••••••• 67", isFindable = true, isConfirmedInTelegram = true)

    private fun TestScope.ownNumber(me: FakeMeApi = FakeMeApi(), store: FakeContactMatchStore = FakeContactMatchStore()) = DefaultOwnPhoneNumber(
        lookupClient = lookupClient,
        platform = FakeAgentPlatformClient(me = me),
        rules = FakeSpiralPhoneLookupRules(failureResult = { failure }, refusalResult = { refusal }),
        memory = memory,
        matrixClient = FakeMatrixClient(sessionId = A_SESSION_ID),
        matcher = matcher,
        store = store,
        sessionCoroutineScope = backgroundScope,
    )

    private fun body(phone: String?, isAvailable: Boolean = true, isAllowed: Boolean = phone != null) = PhoneLookupAnswer.Http(
        200,
        """{"available":$isAvailable,"phone":$phone,"reconfirm_needed":false,""" +
            """"lookup":{"allowed":$isAllowed,"remaining_today":3000,"resets_at":"2026-12-22T00:00:00Z"},"new_field":1}""",
    )

    private fun phone(via: String = "telegram") = """{"display":"+380 ••••••• 67","calling_code":"380","region":"UA","last_digits":"67",""" +
        """"discoverable":true,"verified_at":"2026-12-21T10:15:00Z","verified_via":"$via"}"""

    private fun aResponse(isFindable: Boolean) = PhoneResponse(
        available = true,
        lookup = LookupStatus(allowed = true, remainingToday = 3000, resetsAt = Instant.fromEpochMilliseconds(0)),
        reconfirmNeeded = false,
        phone = PhoneView("380", isFindable, "+380 ••••••• 67", "67", Instant.fromEpochMilliseconds(0), "telegram", "UA"),
    )

    private fun aStore() = FakeContactMatchStore(mapOf(A_SESSION_ID to listOf(ContactMatch("id", "key", E164("+380501234567"), A_USER_ID_2))))

    @Test
    fun `the platform's answer is the number as it may be shown, whoever added it where`() = runTest {
        val own = ownNumber()
        lookupClient.statusResult = { body(phone()) }
        assertThat(own.refresh()).isTrue()
        assertThat(own.state.value).isEqualTo(OwnPhoneNumberState.Known(hasNumber = true, mayLookUp = true, number = number))
        for (via in listOf("stub", "sms", "pigeon")) {
            lookupClient.statusResult = { body(phone(via)) }
            own.refresh()
            assertWithMessage(via).that((own.state.value as OwnPhoneNumberState.Known).number!!.isConfirmedInTelegram).isFalse()
        }
        // Held: Rust's to say, whatever the body has
        refusal = PhoneLookupFailure.NumberRequired
        own.refresh()
        val held = OwnPhoneNumberState.Known(hasNumber = true, mayLookUp = false, number = number.copy(isConfirmedInTelegram = false))
        assertThat(own.state.value).isEqualTo(held)
        refusal = null
        lookupClient.statusResult = { body(phone(), isAllowed = false) }
        own.refresh()
        assertThat((own.state.value as OwnPhoneNumberState.Known).mayLookUp).isTrue()
        lookupClient.statusResult = { body(null) }
        refusal = PhoneLookupFailure.NumberRequired
        own.refresh()
        assertThat(own.state.value).isEqualTo(OwnPhoneNumberState.Known(hasNumber = false, mayLookUp = false, number = null))
        refusal = PhoneLookupFailure.Unavailable
        own.refresh()
        assertThat(own.state.value).isEqualTo(OwnPhoneNumberState.Unavailable)
    }

    @Test
    fun `what is no answer changes nothing, and a server without the route stays unknown`() = runTest {
        val own = ownNumber()
        failure = PhoneLookupFailure.Server(404)
        assertThat(own.refresh()).isFalse()
        assertThat(own.state.value).isEqualTo(OwnPhoneNumberState.Unknown)
        assertThat(memory.kept).isNull()
        failure = null
        lookupClient.statusResult = { body(phone()) }
        own.refresh()
        val known = own.state.value
        for (error in listOf(PhoneLookupFailure.Network(false), PhoneLookupFailure.Server(502), PhoneLookupFailure.Unauthorized)) {
            failure = error
            assertThat(own.refresh()).isFalse()
            assertThat(own.state.value).isEqualTo(known)
        }
        failure = null
        lookupClient.statusResult = { PhoneLookupAnswer.Http(200, "<html>") }
        assertThat(own.refresh()).isFalse()
        assertThat(own.state.value).isEqualTo(known)
    }

    @Test
    fun `Rust's «off» and «not for this account» hide the feature`() = runTest {
        for (off in listOf(PhoneLookupFailure.Unavailable, PhoneLookupFailure.NotForThisAccount)) {
            failure = off
            refusal = off
            val own = ownNumber()
            assertThat(own.refresh()).isTrue()
            assertThat(own.state.value).isEqualTo(OwnPhoneNumberState.Unavailable)
        }
    }

    @Test
    fun `the next start begins with what was known, unless a read was faster`() = runTest {
        val remembered = OwnPhoneNumberState.Known(hasNumber = true, mayLookUp = true, number = null)
        memory.kept = remembered
        val own = ownNumber()
        runCurrent()
        assertThat(own.state.value).isEqualTo(remembered)
        val fast = ownNumber()
        lookupClient.statusResult = { body(null) }
        fast.refresh()
        memory.kept = remembered
        runCurrent()
        assertThat((fast.state.value as OwnPhoneNumberState.Known).hasNumber).isFalse()
    }

    @Test
    fun `an account that may not look up any more has its store emptied by Rust's rule, also when no match is left in it`() = runTest {
        val memoryAlone = FakeContactMatchStore().apply { remember(A_SESSION_ID, 0, "a memory") }
        for ((refused, body) in listOf(PhoneLookupFailure.NumberRequired to body(null), PhoneLookupFailure.NotForThisAccount to body(phone()))) {
            refusal = refused
            lookupClient.statusResult = { body }
            ownNumber().refresh()
            assertWithMessage("$refused, nothing kept").that(matcher.rounds).isEmpty()
            for (store in listOf(aStore(), memoryAlone)) {
                ownNumber(store = store).refresh()
                assertWithMessage("$refused").that(matcher.rounds).containsExactly(PhoneLookupReason.Refreshed)
                matcher.rounds.clear()
            }
        }
        // It may, or phone numbers are off, which may be a pause, or nobody knows: whoever was found stays
        for ((refused, failed) in listOf(null to null, PhoneLookupFailure.Unavailable to null, null to PhoneLookupFailure.Server(500))) {
            refusal = refused
            failure = failed
            lookupClient.statusResult = { body(phone()) }
            ownNumber(store = aStore()).refresh()
        }
        assertThat(matcher.rounds).isEmpty()
    }

    @Test
    fun `a refusal without the number's own body is no number`() = runTest {
        refusal = PhoneLookupFailure.NumberRequired
        failure = PhoneLookupFailure.NumberRequired
        lookupClient.statusResult = { PhoneLookupAnswer.Http(403, "") }
        val own = ownNumber()
        assertThat(own.refresh()).isTrue()
        assertThat(own.state.value).isEqualTo(OwnPhoneNumberState.Known(hasNumber = false, mayLookUp = false, number = null))
    }

    @Test
    fun `removing the number takes it and the matches, and a refusal leaves both`() = runTest {
        lookupClient.statusResult = { body(phone()) }
        val refused = ownNumber(FakeMeApi(deletePhoneResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }), aStore())
        refused.refresh()
        assertThat(refused.remove()).isFalse()
        assertThat((refused.state.value as OwnPhoneNumberState.Known).number).isEqualTo(number)
        assertThat(matcher.rounds).isEmpty()
        val store = aStore()
        val removed = ownNumber(FakeMeApi(deletePhoneResult = { AgentPlatformResult.Success(Unit) }), store)
        removed.refresh()
        // From here on the network is gone, as a round's own read of the number would find
        lookupClient.statusResult = { PhoneLookupAnswer.NotSent }
        failure = PhoneLookupFailure.Network(mayHaveBeenSent = false)
        matcher.refreshResult = { MatchRefresh.Ended(PhoneLookupResult.Failed(PhoneLookupFailure.Network(mayHaveBeenSent = false))) }
        // An app killed between the two is left with a number that is gone, and not with the matches
        var wereMatchesGone: Boolean? = null
        memory.onWrite = { wereMatchesGone = store.held(A_SESSION_ID).isEmpty }
        assertThat(removed.remove()).isTrue()
        assertThat(wereMatchesGone).isTrue()
        assertThat(removed.state.value).isEqualTo(OwnPhoneNumberState.Known(hasNumber = false, mayLookUp = false, number = null))
        assertThat(store.held(A_SESSION_ID).isEmpty).isTrue()
    }

    @Test
    fun `a page closed as the server says yes keeps nothing of what the number found`() = runTest {
        lateinit var page: Job
        val store = aStore()
        val own = ownNumber(
            me = FakeMeApi(deletePhoneResult = {
                page.cancel()
                AgentPlatformResult.Success(Unit)
            }),
            store = store,
        )
        page = launch { own.remove() }
        page.join()
        assertThat(store.held(A_SESSION_ID).isEmpty).isTrue()
    }

    @Test
    fun `the switch shows what the platform answered, and a read that began before it doesn't undo it`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val own = ownNumber(FakeMeApi(patchPhoneResult = { AgentPlatformResult.Success(aResponse(isFindable = it.discoverable)) }))
        lookupClient.statusResult = {
            gate.await()
            body(phone())
        }
        launch { own.refresh() }
        runCurrent()
        val change = launch { assertThat(own.setFindable(false)).isTrue() }
        runCurrent()
        gate.complete(Unit)
        change.join()
        val changed = own.state.value as OwnPhoneNumberState.Known
        assertThat(changed.number!!.isFindable).isFalse()
        // Which the switch says nothing of
        assertThat(changed.mayLookUp).isTrue()
    }

    @Test
    fun `nothing of the number is printed`() {
        assertThat(OwnPhoneNumberState.Known(hasNumber = true, mayLookUp = true, number = number).toString()).doesNotContain("67")
    }
}
