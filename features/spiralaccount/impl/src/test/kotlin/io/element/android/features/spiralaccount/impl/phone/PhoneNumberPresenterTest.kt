/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.phone

import androidx.lifecycle.Lifecycle
import app.cash.turbine.Event
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.spiralcontacts.api.PhoneLinkState
import io.element.android.libraries.spiralcontacts.test.FakeOwnPhoneNumber
import io.element.android.libraries.spiralcontacts.test.FakePhoneLinks
import io.element.android.libraries.spiralcontacts.test.aKnownNumber
import io.element.android.libraries.spiralcontacts.test.anOwnNumber
import io.element.android.libraries.spiralcontacts.test.noNumber
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class PhoneNumberPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val lifecycleOwner = FakeLifecycleOwner(Lifecycle.State.RESUMED)

    private val links = FakePhoneLinks()
    private val opened = mutableListOf<String>()
    private var hasBrowser = true
    private var resumed = 0
    private var isPageOpen = false
    private val pages = object : PhonePages {
        override fun isOpen(sessionId: SessionId) = isPageOpen

        override fun resume(sessionId: SessionId) = isPageOpen.also { if (it) resumed++ }

        override suspend fun open(sessionId: SessionId, url: String): Boolean {
            if (hasBrowser) opened += url
            return hasBrowser
        }
    }

    private fun test(own: FakeOwnPhoneNumber, validate: suspend TurbineTestContext<PhoneNumberState>.() -> Unit) = runTest {
        PhoneNumberPresenter(own, links, pages, FakeMatrixClient(), backgroundScope).testWithLifecycleOwner(lifecycleOwner) {
            validate()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TurbineTestContext<PhoneNumberState>.await(isIt: (PhoneNumberState) -> Boolean): PhoneNumberState {
        while (true) awaitItem().let { if (isIt(it)) return it }
    }

    @Test
    fun `the number is read on opening, a failure can be tried again, and what is known stays through a later one`() {
        val own = FakeOwnPhoneNumber(aKnownNumber(number = null), refreshResult = { false })
        test(own) {
            assertThat(awaitItem().content).isEqualTo(PhoneNumberContent.Loading)
            val failed = await { it.content == PhoneNumberContent.Failed }
            own.refreshResult = {
                state.value = aKnownNumber()
                true
            }
            failed.eventSink(PhoneNumberEvent.Retry)
            await { it.content == PhoneNumberContent.Number(anOwnNumber()) }
            val again = CompletableDeferred<Unit>()
            own.refreshResult = {
                again.complete(Unit)
                false
            }
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            again.await()
            assertThat(own.refreshes).isEqualTo(3)
            cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<PhoneNumberState>>().forEach {
                assertThat(it.value.content).isEqualTo(PhoneNumberContent.Number(anOwnNumber()))
            }
        }
    }

    @Test
    fun `without a network a number that is only remembered says it couldn't be read, and the page stays`() {
        val remembered = OwnPhoneNumberState.Known(hasNumber = true, mayLookUp = true, number = null)
        test(FakeOwnPhoneNumber(remembered, refreshResult = { false })) {
            assertThat(await { it.content != PhoneNumberContent.Loading }.content).isEqualTo(PhoneNumberContent.Failed)
        }
    }

    @Test
    fun `a number that went to another account or was removed elsewhere leaves the page to add one, when it comes back into view`() {
        val own = FakeOwnPhoneNumber(aKnownNumber())
        test(own) {
            await { it.content is PhoneNumberContent.Number }
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            own.refreshResult = {
                state.value = noNumber()
                true
            }
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            await { it.content == PhoneNumberContent.NoNumber }
        }
    }

    @Test
    fun `the switch moves at once, nothing else starts meanwhile, and it goes back with an error when it wasn't changed`() {
        val answer = CompletableDeferred<Boolean>()
        val asked = mutableListOf<Boolean>()
        val own = FakeOwnPhoneNumber(aKnownNumber(), setFindableResult = {
            asked += it
            answer.await()
        })
        test(own) {
            await { it.isFindable }.eventSink(PhoneNumberEvent.SetFindable(false))
            val moving = await { !it.isFindable }
            moving.eventSink(PhoneNumberEvent.SetFindable(true))
            moving.eventSink(PhoneNumberEvent.Remove)
            answer.complete(false)
            val failed = await { it.problem == PhoneNumberProblem.NotSaved }
            assertThat(failed.isRemoving).isFalse()
            assertThat(failed.isFindable).isTrue()
            assertThat(failed.isConfirmingRemoval).isFalse()
            assertThat(asked).containsExactly(false)
            assertThat(own.refreshes).isEqualTo(2)
            failed.eventSink(PhoneNumberEvent.DismissProblem)
            await { it.problem == null }
        }
    }

    @Test
    fun `the number is removed only after the question, and then one can be added again`() {
        var removals = 0
        val answer = CompletableDeferred<Unit>()
        val own = FakeOwnPhoneNumber(aKnownNumber(), removeResult = {
            removals++
            answer.await()
            state.value = noNumber()
            true
        })
        test(own) {
            await { it.content is PhoneNumberContent.Number }.eventSink(PhoneNumberEvent.Remove)
            await { it.isConfirmingRemoval }.eventSink(PhoneNumberEvent.DismissRemoval)
            val state = await { !it.isConfirmingRemoval }
            assertThat(removals).isEqualTo(0)
            state.eventSink(PhoneNumberEvent.Remove)
            await { it.isConfirmingRemoval }.eventSink(PhoneNumberEvent.ConfirmRemoval)
            await { it.isRemoving }
            answer.complete(Unit)
            await { it.content == PhoneNumberContent.NoNumber }
            assertThat(removals).isEqualTo(1)
        }
    }

    @Test
    fun `adding and changing ask for a page once, and open it in the browser`() {
        for (own in listOf(noNumber(), aKnownNumber())) {
            opened.clear()
            var asked = 0
            val answer = CompletableDeferred<String>()
            links.startResult = {
                asked++
                answer.await()
            }
            test(FakeOwnPhoneNumber(own)) {
                await { it.content != PhoneNumberContent.Loading }.eventSink(PhoneNumberEvent.OpenPage)
                val opening = await { it.isOpeningPage }
                opening.eventSink(PhoneNumberEvent.OpenPage)
                opening.eventSink(PhoneNumberEvent.Remove)
                answer.complete(PAGE)
                val state = await { !it.isOpeningPage }
                assertThat(state.problem).isNull()
                assertThat(state.isConfirmingRemoval).isFalse()
                assertThat(opened).containsExactly(PAGE)
                assertThat(asked).isEqualTo(1)
            }
        }
    }

    @Test
    fun `a page left open for its code is brought back, and no new one ends it`() {
        links.startResult = { error("a new page") }
        test(FakeOwnPhoneNumber(noNumber())) {
            assertThat(await { it.content == PhoneNumberContent.NoNumber }.isPageOpen).isFalse()
            isPageOpen = true
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            await { it.isPageOpen }.eventSink(PhoneNumberEvent.OpenPage)
            assertThat(resumed).isEqualTo(1)
            isPageOpen = false
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            await { !it.isPageOpen }
        }
    }

    @Test
    fun `no page, one that isn't https, or no browser is said`() {
        for ((url, isThereABrowser) in listOf(null to true, "http://id.spiral.md/phone/link?ticket=Hc" to true, "javascript:alert(1)" to true, PAGE to false)) {
            hasBrowser = isThereABrowser
            links.startResult = { url }
            test(FakeOwnPhoneNumber(noNumber())) {
                await { it.content == PhoneNumberContent.NoNumber }.eventSink(PhoneNumberEvent.OpenPage)
                await { it.problem == PhoneNumberProblem.PageNotOpened }.eventSink(PhoneNumberEvent.DismissProblem)
                await { it.problem == null }
            }
        }
        assertThat(opened).isEmpty()
    }

    @Test
    fun `a person who left before the page came isn't followed by it`() {
        val answer = CompletableDeferred<String>()
        links.startResult = { answer.await() }
        test(FakeOwnPhoneNumber(noNumber())) {
            await { it.content == PhoneNumberContent.NoNumber }.eventSink(PhoneNumberEvent.OpenPage)
            await { it.isOpeningPage }
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            await { !it.isOpeningPage }
            answer.complete(PAGE)
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            cancelAndIgnoreRemainingEvents()
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `a confirmed number on its way holds everything else, and each end has its words`() {
        val own = FakeOwnPhoneNumber(noNumber())
        links.state.value = PhoneLinkState.Finishing
        test(own) {
            val finishing = await { it.isFinishing && it.content == PhoneNumberContent.NoNumber }
            finishing.eventSink(PhoneNumberEvent.OpenPage)
            for ((end, problem) in listOf(
                PhoneLinkEnd.OtherAccount to PhoneNumberProblem.OtherAccount,
                PhoneLinkEnd.Expired to PhoneNumberProblem.LinkExpired,
                PhoneLinkEnd.Taken to PhoneNumberProblem.Taken,
                PhoneLinkEnd.TooManyTries to PhoneNumberProblem.TooManyTries,
                PhoneLinkEnd.Failed to PhoneNumberProblem.Failed,
                PhoneLinkEnd.NotSent to PhoneNumberProblem.NotFinished,
            )) {
                links.state.value = PhoneLinkState.Ended(end)
                val ended = await { it.problem == problem }
                assertThat(ended.isFinishing).isFalse()
                if (problem == PhoneNumberProblem.NotFinished) ended.eventSink(PhoneNumberEvent.FinishAgain)
                ended.eventSink(PhoneNumberEvent.DismissProblem)
                await { it.problem == null }
            }
            assertThat(links.sentAgain).isEqualTo(1)
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `a server that turned the feature off closes the page too`() = test(FakeOwnPhoneNumber(OwnPhoneNumberState.Unavailable)) {
        assertThat(awaitItem().content).isEqualTo(PhoneNumberContent.Gone)
    }
}

private const val PAGE = "https://id.spiral.md/phone/link?ticket=Hc"
