/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.privacy

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AiConsentRowPresenterTest {
    private val snackbarDispatcher = SnackbarDispatcher()

    @Test
    fun `nothing known - placeholder, then what the platform says`() = runTest {
        val read = CompletableDeferred<AiConsentRead>()
        val presenter = aPresenter(FakeAiConsentService(refreshResult = { read.await() }))
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            assertThat(awaitItem().row).isEqualTo(AiConsentRow.Reading)
            read.complete(AiConsentRead.Known(aConsent(granted = true)))
            assertThat(awaitRow { it !is AiConsentRow.Reading }).isEqualTo(AiConsentRow.Known(granted = true))
        }
    }

    @Test
    fun `remembered - drawn first, and a tap does nothing until the read answers`() = runTest {
        val read = CompletableDeferred<AiConsentRead>()
        val service = FakeAiConsentService(initialValue = aConsent(granted = true), refreshResult = { read.await() })
        val presenter = aPresenter(service)
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            val first = awaitItem()
            assertThat(first.row).isEqualTo(AiConsentRow.Remembered(granted = true))
            // FakeAiConsentService fails any set: a tap that reached it would end the test
            first.eventSink(AiConsentRowEvent.Set(granted = false))
            expectNoEvents()

            read.complete(AiConsentRead.Known(aConsent(granted = false)))
            assertThat(awaitRow { it !is AiConsentRow.Remembered }).isEqualTo(AiConsentRow.Known(granted = false))
        }
    }

    @Test
    fun `a switch saves, then shows what the platform answered`() = runTest {
        val save = CompletableDeferred<Result<Unit>>()
        val service = FakeAiConsentService(
            refreshResult = { AiConsentRead.Known(aConsent(granted = false)) },
            setResult = { save.await() },
        )
        val presenter = aPresenter(service)
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitState { it is AiConsentRow.Known }.eventSink(AiConsentRowEvent.Set(granted = true))
            assertThat(awaitItem().row).isEqualTo(AiConsentRow.Saving(granted = true))

            service.value.value = aConsent(granted = true)
            save.complete(Result.success(Unit))
            assertThat(awaitItem().row).isEqualTo(AiConsentRow.Known(granted = true))
        }
    }

    @Test
    fun `a save that fails goes back to what was, and says so`() = runTest {
        val service = FakeAiConsentService(
            refreshResult = { AiConsentRead.Known(aConsent(granted = false)) },
            setResult = { Result.failure(IllegalStateException("offline")) },
        )
        val presenter = aPresenter(service)
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitState { it is AiConsentRow.Known }.eventSink(AiConsentRowEvent.Set(granted = true))
            assertThat(awaitItem().row).isEqualTo(AiConsentRow.Saving(granted = true))
            assertThat(awaitItem().row).isEqualTo(AiConsentRow.Known(granted = false))
            assertThat(snackbarDispatcher.snackbarMessage.filterNotNull().first().messageResId).isEqualTo(SpiralStrings.screen_ai_consent_prompt_failed)
        }
    }

    @Test
    fun `a failed read says so, never hides the row, and Retry reads again`() = runTest {
        var reads = 0
        val service = FakeAiConsentService(
            initialValue = aConsent(granted = true),
            refreshResult = { if (++reads == 1) AiConsentRead.Failed else AiConsentRead.Known(aConsent(granted = true)) },
        )
        val presenter = aPresenter(service)
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitState { it == AiConsentRow.Failed }.eventSink(AiConsentRowEvent.Retry)
            assertThat(awaitRow { it != AiConsentRow.Failed && it !is AiConsentRow.Remembered }).isEqualTo(AiConsentRow.Known(granted = true))
            assertThat(reads).isEqualTo(2)
        }
    }

    @Test
    fun `a server without a platform - no row`() = runTest {
        val presenter = aPresenter(FakeAiConsentService(refreshResult = { AiConsentRead.NoPlatform }))
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            assertThat(awaitRow { it != AiConsentRow.Reading }).isEqualTo(AiConsentRow.NoPlatform)
        }
    }

    private suspend fun ReceiveTurbine<AiConsentRowState>.awaitState(predicate: (AiConsentRow) -> Boolean): AiConsentRowState {
        while (true) {
            val state = awaitItem()
            if (predicate(state.row)) return state
        }
    }

    private suspend fun ReceiveTurbine<AiConsentRowState>.awaitRow(predicate: (AiConsentRow) -> Boolean) = awaitState(predicate).row

    private fun aPresenter(service: FakeAiConsentService) = AiConsentRowPresenter(service = service, snackbarDispatcher = snackbarDispatcher)

    private fun aConsent(granted: Boolean) = AiConsent(granted = granted, currentVersion = "v2", decidedVersion = "v2")
}
