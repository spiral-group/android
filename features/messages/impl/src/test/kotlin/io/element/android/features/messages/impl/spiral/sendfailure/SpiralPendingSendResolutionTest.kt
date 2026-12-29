/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.sendfailure

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailureFactory
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureEvent
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailurePresenter
import io.element.android.features.messages.impl.fixtures.aMessageEvent
import io.element.android.features.messages.impl.timeline.model.SpiralFailedReaction
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.SendTarget
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_TRANSACTION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.A_USER_ID_3
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import timber.log.Timber

/**
 * A sent message's edit, removal or reaction that encryption refused for a verified user's problem opens Element's resolve sheet for that
 * request, which sends it again by its target or drops it (1.0.5; iOS `fix/1.0.5-unsent-reason`).
 */
class SpiralPendingSendResolutionTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val logs = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            logs += message
        }
    }.also { Timber.plant(it) }

    @After
    fun tearDown() = Timber.uproot(tree)

    private val unsignedDevices = LocalEventSendState.Failed.VerifiedUserHasUnsignedDevice(
        devices = mapOf(A_USER_ID_2 to listOf(DeviceId("NEWDEVICE")), A_USER_ID_3 to listOf(DeviceId("OTHER"))),
        isRecoverable = false,
    )
    private val changedIdentity = LocalEventSendState.Failed.VerifiedUserChangedIdentity(users = listOf(A_USER_ID_2), isRecoverable = false)

    @Test
    fun `a refused edit opens the sheet for its first user, with Discard`() = runTest {
        createResolveVerifiedUserSendFailurePresenter().test {
            awaitItem().eventSink(computeFor(aRefusedEdit(unsignedDevices)))
            val sheet = consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
            assertThat(sheet.verifiedUserSendFailure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther(A_USER_ID_2.value))
            assertThat(sheet.canDiscard).isTrue()
        }
    }

    @Test
    fun `a refused removal and a refused reaction open it too`() = runTest {
        val removal = aMessageEvent(sendState = null).copy(redactionSendState = changedIdentity)
        val reaction = aMessageEvent(sendState = null).copy(failedReaction = SpiralFailedReaction("👍", changedIdentity))
        for (event in listOf(removal, reaction)) {
            createResolveVerifiedUserSendFailurePresenter().test {
                awaitItem().eventSink(computeFor(event))
                val sheet = consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                assertThat(sheet.verifiedUserSendFailure).isEqualTo(VerifiedUserSendFailure.ChangedIdentity(A_USER_ID_2.value))
                assertThat(sheet.canDiscard).isTrue()
            }
        }
    }

    @Test
    fun `send anyway sets aside each user's devices, and the last one sends the edit again`() = runTest {
        val ignoreDeviceTrust = lambdaRecorder { _: Map<UserId, List<DeviceId>> -> Result.success(Unit) }
        val retry = lambdaRecorder<Result<Boolean>> { Result.success(true) }
        val event = aRefusedEdit(unsignedDevices)
        createResolveVerifiedUserSendFailurePresenter(FakeSpiralRoomEvents(ignoreDeviceTrustResult = ignoreDeviceTrust)).test {
            awaitItem().eventSink(computeFor(event, retry = { retry() }))
            consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                .eventSink(ResolveVerifiedUserSendFailureEvent.ResolveAndResend)
            // The next user, on the same sheet: nothing sent yet
            val next = consumeItemsUntilPredicate { it.verifiedUserSendFailure == VerifiedUserSendFailure.UnsignedDevice.FromOther(A_USER_ID_3.value) }
                .last()
            retry.assertions().isNeverCalled()
            next.eventSink(ResolveVerifiedUserSendFailureEvent.ResolveAndResend)
            consumeItemsUntilPredicate { it.verifiedUserSendFailure == VerifiedUserSendFailure.None }
            ignoreDeviceTrust.assertions().isCalledExactly(2).withSequence(
                listOf(value(mapOf(A_USER_ID_2 to listOf(DeviceId("NEWDEVICE"))))),
                listOf(value(mapOf(A_USER_ID_3 to listOf(DeviceId("OTHER"))))),
            )
            retry.assertions().isCalledOnce()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `send anyway for a changed identity withdraws the verification, then sends it again`() = runTest {
        val withdraw = lambdaRecorder { _: List<UserId> -> Result.success(Unit) }
        val retry = lambdaRecorder<Result<Boolean>> { Result.success(true) }
        createResolveVerifiedUserSendFailurePresenter(FakeSpiralRoomEvents(withdrawVerificationResult = withdraw)).test {
            awaitItem().eventSink(computeFor(aRefusedEdit(changedIdentity), retry = { retry() }))
            consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                .eventSink(ResolveVerifiedUserSendFailureEvent.ResolveAndResend)
            consumeItemsUntilPredicate { it.verifiedUserSendFailure == VerifiedUserSendFailure.None }
            withdraw.assertions().isCalledOnce().with(value(listOf(A_USER_ID_2)))
            retry.assertions().isCalledOnce()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `retry sends it again, and finding nothing left closes the sheet`() = runTest {
        val retry = lambdaRecorder<Result<Boolean>> { Result.success(false) }
        createResolveVerifiedUserSendFailurePresenter().test {
            awaitItem().eventSink(computeFor(aRefusedEdit(changedIdentity), retry = { retry() }))
            consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                .eventSink(ResolveVerifiedUserSendFailureEvent.Retry)
            val closed = consumeItemsUntilPredicate { it.verifiedUserSendFailure == VerifiedUserSendFailure.None }.last()
            assertThat(closed.retryAction).isEqualTo(AsyncAction.Success(Unit))
            retry.assertions().isCalledOnce()
        }
    }

    @Test
    fun `discard drops it and closes the sheet`() = runTest {
        val abort = lambdaRecorder<Result<Boolean>> { Result.success(true) }
        createResolveVerifiedUserSendFailurePresenter().test {
            awaitItem().eventSink(computeFor(aRefusedEdit(changedIdentity), abort = { abort() }))
            consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                .eventSink(ResolveVerifiedUserSendFailureEvent.Discard)
            val closed = consumeItemsUntilPredicate { it.verifiedUserSendFailure == VerifiedUserSendFailure.None }.last()
            assertThat(closed.discardAction).isEqualTo(AsyncAction.Success(Unit))
            abort.assertions().isCalledOnce()
        }
    }

    @Test
    fun `a failed discard keeps the sheet and says so, until the person saw it`() = runTest {
        createResolveVerifiedUserSendFailurePresenter().test {
            awaitItem().eventSink(computeFor(aRefusedEdit(changedIdentity), abort = { Result.failure(AN_EXCEPTION) }))
            consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                .eventSink(ResolveVerifiedUserSendFailureEvent.Discard)
            val failed = consumeItemsUntilPredicate { it.discardAction is AsyncAction.Failure }.last()
            assertThat(failed.hasFailed).isTrue()
            assertThat(failed.verifiedUserSendFailure).isEqualTo(VerifiedUserSendFailure.ChangedIdentity(A_USER_ID_2.value))
            failed.eventSink(ResolveVerifiedUserSendFailureEvent.ClearFailure)
            val cleared = consumeItemsUntilPredicate { !it.hasFailed }.last()
            assertThat(cleared.verifiedUserSendFailure).isEqualTo(VerifiedUserSendFailure.ChangedIdentity(A_USER_ID_2.value))
        }
    }

    @Test
    fun `the message's own refused send with a send handle stays Element's, without Discard`() = runTest {
        val event = aMessageEvent(transactionId = A_TRANSACTION_ID, sendState = changedIdentity)
        createResolveVerifiedUserSendFailurePresenter().test {
            awaitItem().eventSink(computeFor(event))
            val sheet = consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
            assertThat(sheet.canDiscard).isFalse()
        }
    }

    @Test
    fun `a refusal that names no one gets no resolver, nor does anything but a verified user's refusal`() {
        val room = FakeJoinedRoom()
        val pending = SpiralPendingSend(SendTarget.Edit, retry = { lambdaError() }, abort = { lambdaError() })
        val noOne = aRefusedEdit(LocalEventSendState.Failed.VerifiedUserChangedIdentity(users = emptyList(), isRecoverable = false))
        val other = aRefusedEdit(LocalEventSendState.Failed.Unknown("error", isRecoverable = false))
        assertThat(spiralPendingSendResolver(room, noOne, pending)).isNull()
        assertThat(spiralPendingSendResolver(room, other, pending)).isNull()
        assertThat(spiralPendingSendResolver(room, aRefusedEdit(changedIdentity), null)).isNull()
    }

    @Test
    fun `the pending send goes through the timeline with the item's id and the failed target`() = runTest {
        val event = aRefusedEdit(changedIdentity)
        val retried = lambdaRecorder { _: Any, _: SendTarget -> Result.success(true) }
        val pending = event.spiralPendingSend(retry = { id, target -> retried(id, target) }, abort = { _, _ -> lambdaError() })!!
        assertThat(pending.target).isEqualTo(SendTarget.Edit)
        pending.retry()
        retried.assertions().isCalledOnce().with(value(event.eventOrTransactionId), value(SendTarget.Edit))
    }

    @Test
    fun `a set-aside that fails sends nothing and keeps the same user on the sheet, saying so`() = runTest {
        val retry = lambdaRecorder<Result<Boolean>> { Result.success(true) }
        val events = FakeSpiralRoomEvents(ignoreDeviceTrustResult = { Result.failure(AN_EXCEPTION) })
        createResolveVerifiedUserSendFailurePresenter(events).test {
            awaitItem().eventSink(computeFor(aRefusedEdit(unsignedDevices), retry = { retry() }))
            consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                .eventSink(ResolveVerifiedUserSendFailureEvent.ResolveAndResend)
            val failed = consumeItemsUntilPredicate { it.resolveAction is AsyncAction.Failure }.last()
            assertThat(failed.hasFailed).isTrue()
            assertThat(failed.verifiedUserSendFailure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther(A_USER_ID_2.value))
            retry.assertions().isNeverCalled()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a withdrawal that fails sends nothing either`() = runTest {
        val retry = lambdaRecorder<Result<Boolean>> { Result.success(true) }
        val events = FakeSpiralRoomEvents(withdrawVerificationResult = { Result.failure(AN_EXCEPTION) })
        createResolveVerifiedUserSendFailurePresenter(events).test {
            awaitItem().eventSink(computeFor(aRefusedEdit(changedIdentity), retry = { retry() }))
            consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                .eventSink(ResolveVerifiedUserSendFailureEvent.ResolveAndResend)
            val failed = consumeItemsUntilPredicate { it.resolveAction is AsyncAction.Failure }.last()
            assertThat(failed.verifiedUserSendFailure).isEqualTo(VerifiedUserSendFailure.ChangedIdentity(A_USER_ID_2.value))
            retry.assertions().isNeverCalled()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a retry that fails, or a send anyway whose sending fails, keeps the sheet and says so`() = runTest {
        createResolveVerifiedUserSendFailurePresenter().test {
            awaitItem().eventSink(computeFor(aRefusedEdit(changedIdentity), retry = { Result.failure(AN_EXCEPTION) }))
            consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                .eventSink(ResolveVerifiedUserSendFailureEvent.Retry)
            val failed = consumeItemsUntilPredicate { it.retryAction is AsyncAction.Failure }.last()
            assertThat(failed.hasFailed).isTrue()
            assertThat(failed.verifiedUserSendFailure).isEqualTo(VerifiedUserSendFailure.ChangedIdentity(A_USER_ID_2.value))
            cancelAndIgnoreRemainingEvents()
        }
        val withdraw = lambdaRecorder { _: List<UserId> -> Result.success(Unit) }
        createResolveVerifiedUserSendFailurePresenter(FakeSpiralRoomEvents(withdrawVerificationResult = withdraw)).test {
            awaitItem().eventSink(computeFor(aRefusedEdit(changedIdentity), retry = { Result.failure(AN_EXCEPTION) }))
            consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
                .eventSink(ResolveVerifiedUserSendFailureEvent.ResolveAndResend)
            val failed = consumeItemsUntilPredicate { it.resolveAction is AsyncAction.Failure }.last()
            assertThat(failed.hasFailed).isTrue()
            assertThat(failed.verifiedUserSendFailure).isEqualTo(VerifiedUserSendFailure.ChangedIdentity(A_USER_ID_2.value))
            withdraw.assertions().isCalledOnce()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failure's log names the kind of request, never a reaction's key`() = runTest {
        val key = "secret-key-🔑"
        val reaction = aMessageEvent(sendState = null).copy(failedReaction = SpiralFailedReaction(key, changedIdentity))
        val failing: suspend () -> Result<Boolean> = { Result.failure(AN_EXCEPTION) }
        createResolveVerifiedUserSendFailurePresenter(FakeSpiralRoomEvents(withdrawVerificationResult = { Result.success(Unit) })).test {
            awaitItem().eventSink(computeFor(reaction, retry = failing, abort = failing))
            val sheet = consumeItemsUntilPredicate { it.verifiedUserSendFailure != VerifiedUserSendFailure.None }.last()
            sheet.eventSink(ResolveVerifiedUserSendFailureEvent.Retry)
            sheet.eventSink(ResolveVerifiedUserSendFailureEvent.Discard)
            sheet.eventSink(ResolveVerifiedUserSendFailureEvent.ResolveAndResend)
            consumeItemsUntilPredicate { it.discardAction is AsyncAction.Failure && it.retryAction is AsyncAction.Failure }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(logs).isNotEmpty()
        assertThat(logs.filter { key in it || "secret-key" in it }).isEmpty()
        assertThat(logs.all { "reaction" in it }).isTrue()
    }

    @Test
    fun `a failed request comes before one still on its way, which waits behind it`() {
        val failedRemoval = aMessageEvent(sendState = null).copy(
            editSendState = LocalEventSendState.Sending.Event,
            redactionSendState = changedIdentity,
        )
        assertThat(failedRemoval.pendingSend()).isEqualTo(SendTarget.Redaction to changedIdentity)
        val bothOnTheirWay = aMessageEvent(sendState = null).copy(
            editSendState = LocalEventSendState.Sending.Event,
            redactionSendState = LocalEventSendState.Sending.Event,
        )
        assertThat(bothOnTheirWay.pendingSend()).isEqualTo(SendTarget.Edit to LocalEventSendState.Sending.Event)
    }

    @Test
    fun `the message's own send is left to Element's resolver`() {
        val ownSend = aMessageEvent(transactionId = A_TRANSACTION_ID, sendState = changedIdentity)
        assertThat(ownSend.spiralPendingSend(retry = { _, _ -> lambdaError() }, abort = { _, _ -> lambdaError() })).isNull()
        val pending = SpiralPendingSend(SendTarget.Event, retry = { lambdaError() }, abort = { lambdaError() })
        assertThat(spiralPendingSendResolver(FakeJoinedRoom(), ownSend, pending)).isNull()
    }

    private fun aRefusedEdit(state: LocalEventSendState) = aMessageEvent(sendState = null).copy(editSendState = state)

    private fun computeFor(
        event: TimelineItem.Event,
        retry: suspend () -> Result<Boolean> = { lambdaError() },
        abort: suspend () -> Result<Boolean> = { lambdaError() },
    ) = ResolveVerifiedUserSendFailureEvent.ComputeForMessage(
        messageEvent = event,
        pendingSend = event.spiralPendingSend(retry = { _, _ -> retry() }, abort = { _, _ -> abort() }),
    )

    private fun createResolveVerifiedUserSendFailurePresenter(events: FakeSpiralRoomEvents = FakeSpiralRoomEvents()): ResolveVerifiedUserSendFailurePresenter {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                userDisplayNameResult = { userId -> Result.success(userId.value) },
                spiral = FakeSpiralRoom(events = events),
            ),
        )
        return ResolveVerifiedUserSendFailurePresenter(room = room, verifiedUserSendFailureFactory = VerifiedUserSendFailureFactory(room))
    }
}
