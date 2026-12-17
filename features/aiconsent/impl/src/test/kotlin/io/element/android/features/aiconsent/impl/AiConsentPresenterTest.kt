/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.impl

import app.cash.turbine.ReceiveTurbine
import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class AiConsentPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `Allow sends one grant and turns the buttons off for good`() = runTest {
        val sent = mutableListOf<Boolean>()
        val answer = CompletableDeferred<Result<Unit>>()
        val presenter = AiConsentPresenter(FakeAiConsentService(setResult = {
            sent += it
            answer.await()
        }))
        presenter.test {
            val initial = awaitItem()
            assertThat(initial.areButtonsEnabled).isTrue()
            initial.eventSink(AiConsentEvent.Allow)
            val saving = awaitItem()
            assertThat(saving.submit).isEqualTo(AsyncAction.Loading)
            assertThat(saving.areButtonsEnabled).isFalse()
            // A second tap meanwhile, on either button, sends nothing
            saving.eventSink(AiConsentEvent.Allow)
            saving.eventSink(AiConsentEvent.NotNow)
            answer.complete(Result.success(Unit))
            val answered = awaitUntil { it.isAnswered }
            assertThat(answered.isAnswered).isTrue()
            assertThat(answered.areButtonsEnabled).isFalse()
            assertThat(sent).containsExactly(true)
        }
    }

    @Test
    fun `a failed Allow says so, stays on the page and can be tapped again`() = runTest {
        var calls = 0
        val presenter = AiConsentPresenter(
            FakeAiConsentService(setResult = {
                calls++
                if (calls == 1) Result.failure(IllegalStateException("offline")) else Result.success(Unit)
            })
        )
        presenter.test {
            awaitItem().eventSink(AiConsentEvent.Allow)
            val failed = awaitUntil { !it.submit.isLoading() }
            assertThat(failed.submit.isFailure()).isTrue()
            assertThat(failed.isAnswered).isFalse()
            failed.eventSink(AiConsentEvent.DismissError)
            val again = awaitItem()
            assertThat(again.submit).isEqualTo(AsyncAction.Uninitialized)
            assertThat(again.areButtonsEnabled).isTrue()
            again.eventSink(AiConsentEvent.Allow)
            assertThat(awaitUntil { !it.submit.isLoading() }.isAnswered).isTrue()
            assertThat(calls).isEqualTo(2)
        }
    }

    @Test
    fun `Not now goes on, also when it couldn't be saved`() = runTest {
        val sent = mutableListOf<Boolean>()
        val presenter = AiConsentPresenter(FakeAiConsentService(setResult = {
            sent += it
            Result.failure(IllegalStateException("offline"))
        }))
        presenter.test {
            awaitItem().eventSink(AiConsentEvent.NotNow)
            val answered = awaitUntil { !it.submit.isLoading() }
            assertThat(answered.isAnswered).isTrue()
            assertThat(answered.submit.isFailure()).isFalse()
            assertThat(sent).containsExactly(false)
        }
    }

    @Test
    fun `over a tool's arm Allow records the grant, then tells the arm once`() = runTest {
        val sent = mutableListOf<Boolean>()
        val answers = mutableListOf<Boolean>()
        val presenter = AiConsentPresenter(
            FakeAiConsentService(setResult = {
                sent += it
                Result.success(Unit)
            }),
            AiConsentToolAsk(toolName = 1, onAnswered = { answers += it }),
        )
        presenter.test {
            val initial = awaitItem()
            assertThat(initial.toolName).isEqualTo(1)
            initial.eventSink(AiConsentEvent.Allow)
            val answered = awaitUntil { it.isAnswered }
            // Answered: Not now no longer answers again
            answered.eventSink(AiConsentEvent.NotNow)
            assertThat(sent).containsExactly(true)
            assertThat(answers).containsExactly(true)
        }
    }

    @Test
    fun `over a tool's arm an Allow after the answer records nothing and tells the arm nothing more`() = runTest {
        val sent = mutableListOf<Boolean>()
        val answers = mutableListOf<Boolean>()
        val presenter = AiConsentPresenter(
            FakeAiConsentService(setResult = {
                sent += it
                Result.success(Unit)
            }),
            AiConsentToolAsk(toolName = 1, onAnswered = { answers += it }),
        )
        presenter.test {
            awaitItem().eventSink(AiConsentEvent.Allow)
            val answered = awaitUntil { it.isAnswered && !it.submit.isLoading() }
            // A second tap that came in after the grant was recorded
            answered.eventSink(AiConsentEvent.Allow)
            expectNoEvents()
            assertThat(sent).containsExactly(true)
            assertThat(answers).containsExactly(true)
        }
    }

    @Test
    fun `over a tool's arm a failed Allow tells the arm nothing and stays`() = runTest {
        val answers = mutableListOf<Boolean>()
        val presenter = AiConsentPresenter(
            FakeAiConsentService(setResult = { Result.failure(IllegalStateException("offline")) }),
            AiConsentToolAsk(toolName = 1, onAnswered = { answers += it }),
        )
        presenter.test {
            awaitItem().eventSink(AiConsentEvent.Allow)
            val failed = awaitUntil { it.submit.isFailure() }
            assertThat(failed.isAnswered).isFalse()
            assertThat(answers).isEmpty()
        }
    }

    @Test
    fun `over a tool's arm Not now records nothing and leaves the tool off`() = runTest {
        val answers = mutableListOf<Boolean>()
        // The fake fails on any write: Not now must not make one
        val presenter = AiConsentPresenter(FakeAiConsentService(), AiConsentToolAsk(toolName = 1, onAnswered = { answers += it }))
        presenter.test {
            awaitItem().eventSink(AiConsentEvent.NotNow)
            val answered = awaitUntil { it.isAnswered }
            answered.eventSink(AiConsentEvent.NotNow)
            assertThat(answers).containsExactly(false)
        }
    }

    @Test
    fun `over a tool's arm Not now waits for an Allow on its way`() = runTest {
        val answer = CompletableDeferred<Result<Unit>>()
        val answers = mutableListOf<Boolean>()
        val presenter = AiConsentPresenter(
            FakeAiConsentService(setResult = { answer.await() }),
            AiConsentToolAsk(toolName = 1, onAnswered = { answers += it }),
        )
        presenter.test {
            awaitItem().eventSink(AiConsentEvent.Allow)
            val saving = awaitItem()
            saving.eventSink(AiConsentEvent.NotNow)
            answer.complete(Result.success(Unit))
            awaitUntil { it.isAnswered }
            assertThat(answers).containsExactly(true)
        }
    }

    private suspend fun ReceiveTurbine<AiConsentState>.awaitUntil(predicate: (AiConsentState) -> Boolean): AiConsentState {
        while (true) {
            val item = awaitItem()
            if (predicate(item)) return item
        }
    }
}
