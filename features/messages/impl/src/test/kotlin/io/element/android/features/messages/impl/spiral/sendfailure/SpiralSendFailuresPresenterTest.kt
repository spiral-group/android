/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.sendfailure

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureEvent
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.aResolveVerifiedUserSendFailureState
import io.element.android.features.messages.impl.fixtures.aMessageEvent
import io.element.android.features.messages.impl.timeline.sendfailure.SendFailureDialogState
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.timeline.item.SendTarget
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/**
 * The pinned list's failed marks and its menu's banner answer as the room's timeline does (1.0.5, as iOS), through the pinned
 * timeline: a verified user's refusal opens the resolve sheet, anything else the plain dialog with Retry and Remove.
 */
class SpiralSendFailuresPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val changedIdentity = LocalEventSendState.Failed.VerifiedUserChangedIdentity(users = listOf(A_USER_ID), isRecoverable = false)
    private val refusedEdit = aMessageEvent(sendState = null).copy(editSendState = changedIdentity)

    @Test
    fun `a refused edit's mark and banner open the sheet, with what the pinned timeline sends again or drops`() = runTest {
        val sentToSheet = mutableListOf<ResolveVerifiedUserSendFailureEvent>()
        val retried = lambdaRecorder { _: EventOrTransactionId, _: SendTarget -> Result.success(true) }
        val aborted = lambdaRecorder { _: EventOrTransactionId, _: SendTarget -> Result.success(true) }
        val presenter = createSpiralSendFailuresPresenter(
            sheet = { sentToSheet += it },
            retry = { id, target -> retried(id, target) },
            abort = { id, target -> aborted(id, target) },
        )
        presenter.test {
            val state = awaitItem()
            state.eventSink(SpiralSendFailuresEvent.ShowSendFailure(refusedEdit))
            state.eventSink(SpiralSendFailuresEvent.ComputeVerifiedUserSendFailure(refusedEdit))
            assertThat(sentToSheet).hasSize(2)
            sentToSheet.forEach {
                val compute = it as ResolveVerifiedUserSendFailureEvent.ComputeForMessage
                assertThat(compute.messageEvent).isEqualTo(refusedEdit)
                assertThat(compute.pendingSend?.target).isEqualTo(SendTarget.Edit)
            }
            val pendingSend = (sentToSheet.first() as ResolveVerifiedUserSendFailureEvent.ComputeForMessage).pendingSend!!
            pendingSend.retry()
            retried.assertions().isCalledOnce().with(value(refusedEdit.eventOrTransactionId), value(SendTarget.Edit))
            aborted.assertions().isNeverCalled()
            // Discard drops it from the pinned timeline, never sends it again
            pendingSend.abort()
            aborted.assertions().isCalledOnce().with(value(refusedEdit.eventOrTransactionId), value(SendTarget.Edit))
            retried.assertions().isCalledOnce()
            assertThat(state.sendFailureDialogState).isEqualTo(SendFailureDialogState.Hidden)
        }
    }

    @Test
    fun `any other failure shows the plain dialog, whose Retry and Remove go through the pinned timeline`() = runTest {
        val unknown = LocalEventSendState.Failed.Unknown("", isRecoverable = false)
        val event = aMessageEvent(sendState = null).copy(redactionSendState = unknown)
        val retried = lambdaRecorder { _: EventOrTransactionId, _: SendTarget -> Result.success(true) }
        val aborted = lambdaRecorder { _: EventOrTransactionId, _: SendTarget -> Result.success(true) }
        val presenter = createSpiralSendFailuresPresenter(retry = { id, t -> retried(id, t) }, abort = { id, t -> aborted(id, t) })
        presenter.test {
            awaitItem().eventSink(SpiralSendFailuresEvent.ShowSendFailure(event))
            val shown = awaitItem()
            assertThat(shown.sendFailureDialogState).isEqualTo(
                SendFailureDialogState.Show(event = event, sendFailureType = SendFailureDialogState.SendFailureType.Unknown)
            )
            shown.eventSink(SpiralSendFailuresEvent.Retry(event))
            assertThat(awaitItem().sendFailureDialogState).isEqualTo(SendFailureDialogState.Hidden)
            shown.eventSink(SpiralSendFailuresEvent.Remove(event))
            advanceUntilIdle()
            retried.assertions().isCalledOnce().with(value(event.eventOrTransactionId), value(SendTarget.Redaction))
            aborted.assertions().isCalledOnce().with(value(event.eventOrTransactionId), value(SendTarget.Redaction))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a refusal naming no one shows the plain dialog`() = runTest {
        val event = aMessageEvent(sendState = null).copy(
            editSendState = LocalEventSendState.Failed.VerifiedUserHasUnsignedDevice(devices = emptyMap(), isRecoverable = false),
        )
        createSpiralSendFailuresPresenter().test {
            awaitItem().eventSink(SpiralSendFailuresEvent.ShowSendFailure(event))
            assertThat(awaitItem().sendFailureDialogState).isEqualTo(
                SendFailureDialogState.Show(event = event, sendFailureType = SendFailureDialogState.SendFailureType.Unknown)
            )
        }
    }

    @Test
    fun `a retry that fails says so`() = runTest {
        val snackbarDispatcher = SnackbarDispatcher()
        val event = aMessageEvent(sendState = null).copy(editSendState = LocalEventSendState.Failed.Unknown("", isRecoverable = false))
        createSpiralSendFailuresPresenter(snackbarDispatcher = snackbarDispatcher, retry = { _, _ -> Result.failure(AN_EXCEPTION) }).test {
            awaitItem().eventSink(SpiralSendFailuresEvent.Retry(event))
            advanceUntilIdle()
            assertThat(snackbarDispatcher.snackbarMessage.first()?.messageResId).isEqualTo(CommonStrings.error_unknown)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `nothing pending or not failed, nothing opens`() = runTest {
        val sentToSheet = mutableListOf<ResolveVerifiedUserSendFailureEvent>()
        createSpiralSendFailuresPresenter(sheet = { sentToSheet += it }).test {
            val state = awaitItem()
            state.eventSink(SpiralSendFailuresEvent.ShowSendFailure(aMessageEvent(sendState = null)))
            state.eventSink(SpiralSendFailuresEvent.ShowSendFailure(aMessageEvent(sendState = null).copy(editSendState = LocalEventSendState.Sending.Event)))
            assertThat(sentToSheet).isEmpty()
            expectNoEvents()
        }
    }

    private fun createSpiralSendFailuresPresenter(
        sheet: (ResolveVerifiedUserSendFailureEvent) -> Unit = {},
        snackbarDispatcher: SnackbarDispatcher = SnackbarDispatcher(),
        retry: suspend (EventOrTransactionId, SendTarget) -> Result<Boolean> = { _, _ -> lambdaError() },
        abort: suspend (EventOrTransactionId, SendTarget) -> Result<Boolean> = { _, _ -> lambdaError() },
    ) = SpiralSendFailuresPresenter(
        resolvePresenter = { aResolveVerifiedUserSendFailureState(eventSink = sheet) },
        snackbarDispatcher = snackbarDispatcher,
        retry = retry,
        abort = abort,
    )
}
