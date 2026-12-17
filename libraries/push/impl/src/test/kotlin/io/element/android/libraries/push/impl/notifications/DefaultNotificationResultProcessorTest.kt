/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications

import android.app.Notification
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.call.api.CallData
import io.element.android.features.call.test.FakeElementCallEntryPoint
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.NotificationResolverException
import io.element.android.libraries.matrix.api.timeline.item.event.EventType
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.AN_EVENT_ID_2
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.push.impl.db.PushRequest
import io.element.android.libraries.push.impl.history.FakePushHistoryService
import io.element.android.libraries.push.impl.notifications.channels.FakeNotificationChannels
import io.element.android.libraries.push.impl.notifications.factories.NotificationAccountParams
import io.element.android.libraries.push.impl.notifications.fake.FakeNotificationCreator
import io.element.android.libraries.push.impl.notifications.fixtures.aFallbackNotifiableEvent
import io.element.android.libraries.push.impl.notifications.fixtures.aNotifiableCallEvent
import io.element.android.libraries.push.impl.notifications.fixtures.aNotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.fixtures.aPushRequest
import io.element.android.libraries.push.impl.notifications.model.FallbackNotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.ResolvedPushEvent
import io.element.android.libraries.push.impl.push.DefaultOnNotifiableEventReceived
import io.element.android.libraries.push.impl.push.FakeMutableBatteryOptimizationStore
import io.element.android.libraries.push.impl.push.FakeOnNotifiableEventReceived
import io.element.android.libraries.push.impl.push.FakeOnRedactedEventReceived
import io.element.android.libraries.push.impl.push.OnNotifiableEventReceived
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStore
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStoreFactory
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.spiralpush.api.SpiralNotificationChannels
import io.element.android.libraries.spiralpush.api.SpiralSignOutState
import io.element.android.services.appnavstate.test.FakeAppNavigationStateService
import io.element.android.services.appnavstate.test.aNavigationState
import io.element.android.services.appnavstate.test.anAppNavigationState
import io.element.android.tests.testutils.lambda.any
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultNotificationResultProcessorTest {
    @Test
    fun `when not able to resolve the event, the banner to disable battery optimization will be displayed`() {
        `test notification resolver failure`(
            notificationResolveResult = { requests: List<PushRequest> ->
                Result.success(
                    requests.associateWith { Result.failure(NotificationResolverException.UnknownError("Unable to resolve event")) }
                )
            },
            shouldSetOptimizationBatteryBanner = true,
        )
    }

    private fun `test notification resolver failure`(
        notificationResolveResult: (List<PushRequest>) -> Result<Map<PushRequest, Result<ResolvedPushEvent>>>,
        shouldSetOptimizationBatteryBanner: Boolean,
    ) {
        runTest {
            val notifiableEventResult =
                lambdaRecorder<SessionId, List<PushRequest>, Result<Map<PushRequest, Result<ResolvedPushEvent>>>> { _, requests ->
                    notificationResolveResult(requests)
                }
            val onPushReceivedResult = lambdaRecorder<String, EventId?, RoomId?, SessionId?, Boolean, Boolean, String?, Unit> { _, _, _, _, _, _, _ -> }
            val pushHistoryService = FakePushHistoryService(
                onPushReceivedResult = onPushReceivedResult,
            )
            val showBatteryOptimizationBannerResult = lambdaRecorder<Unit> {}
            val processor = createDefaultNotificationResultProcessor(
                mutableBatteryOptimizationStore = FakeMutableBatteryOptimizationStore(
                    showBatteryOptimizationBannerResult = showBatteryOptimizationBannerResult,
                ),
                pushHistoryService = pushHistoryService,
            )

            runningProcessor(processor) {
                emit(mapOf(aPushRequest() to Result.failure(IllegalStateException("boom"))))
            }

            notifiableEventResult.assertions()
                .isNeverCalled()
            onPushReceivedResult.assertions()
                .isCalledOnce()
                .with(any(), value(AN_EVENT_ID), value(A_ROOM_ID), value(A_USER_ID), value(false), value(true), any())
            showBatteryOptimizationBannerResult.assertions().let {
                if (shouldSetOptimizationBatteryBanner) {
                    it.isCalledOnce()
                } else {
                    it.isNeverCalled()
                }
            }
        }
    }

    // AGENT-PLATFORM: a push that starts the process finds no channels yet; a notification on a missing channel is dropped
    @Test
    fun `the channels are created before a result is shown`() = runTest {
        val order = mutableListOf<String>()
        val processor = createDefaultNotificationResultProcessor(
            mutableBatteryOptimizationStore = FakeMutableBatteryOptimizationStore(showBatteryOptimizationBannerResult = {}),
            pushHistoryService = FakePushHistoryService(onPushReceivedResult = { _, _, _, _, _, _, _ -> }),
            spiralNotificationChannels = { order += "channels" },
            onNotifiableEventsReceived = { order += "shown" },
        )

        runningProcessor(processor) {
            emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableMessageEvent()))))
        }
        advanceTimeBy(300.milliseconds)

        assertThat(order).containsExactly("channels", "shown").inOrder()
    }

    @Test
    fun `when ringing call PushData is received, the incoming call will be handled`() = runTest {
        val handleIncomingCallLambda = lambdaRecorder<
            CallData,
            EventId,
            UserId,
            String?,
            String?,
            String?,
            String,
            String?,
            Unit,
            > { _, _, _, _, _, _, _, _ -> }
        val elementCallEntryPoint = FakeElementCallEntryPoint(handleIncomingCallResult = handleIncomingCallLambda)
        val onNotifiableEventsReceived = lambdaRecorder<List<NotifiableEvent>, Unit> {}
        val onPushReceivedResult = lambdaRecorder<String, EventId?, RoomId?, SessionId?, Boolean, Boolean, String?, Unit> { _, _, _, _, _, _, _ -> }
        val pushHistoryService = FakePushHistoryService(
            onPushReceivedResult = onPushReceivedResult,
        )
        val processor = createDefaultNotificationResultProcessor(
            elementCallEntryPoint = elementCallEntryPoint,
            onNotifiableEventsReceived = onNotifiableEventsReceived,
            pushHistoryService = pushHistoryService,
        )
        runningProcessor(processor) {
            emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableCallEvent()))))
        }

        advanceTimeBy(300.milliseconds)

        handleIncomingCallLambda.assertions().isCalledOnce()
        onNotifiableEventsReceived.assertions().isNeverCalled()
        onPushReceivedResult.assertions().isCalledOnce()
    }

    @Test
    fun `when notify call PushData is received, the incoming call will be treated as a normal notification`() = runTest {
        val onNotifiableEventsReceived = lambdaRecorder<List<NotifiableEvent>, Unit> {}
        val handleIncomingCallLambda = lambdaRecorder<
            CallData,
            EventId,
            UserId,
            String?,
            String?,
            String?,
            String,
            String?,
            Unit,
            > { _, _, _, _, _, _, _, _ -> }
        val elementCallEntryPoint = FakeElementCallEntryPoint(handleIncomingCallResult = handleIncomingCallLambda)
        val onPushReceivedResult = lambdaRecorder<String, EventId?, RoomId?, SessionId?, Boolean, Boolean, String?, Unit> { _, _, _, _, _, _, _ -> }
        val pushHistoryService = FakePushHistoryService(
            onPushReceivedResult = onPushReceivedResult,
        )
        val processor = createDefaultNotificationResultProcessor(
            elementCallEntryPoint = elementCallEntryPoint,
            onNotifiableEventsReceived = onNotifiableEventsReceived,
            pushHistoryService = pushHistoryService,
        )

        runningProcessor(processor) {
            processor.emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableMessageEvent(type = EventType.RTC_NOTIFICATION)))))
        }

        advanceTimeBy(300.milliseconds)

        handleIncomingCallLambda.assertions().isNeverCalled()
        onNotifiableEventsReceived.assertions().isCalledOnce()
        onPushReceivedResult.assertions().isCalledOnce()
    }

    @Test
    fun `when notify call PushData is received, the incoming call will be treated as a normal notification even if notification are disabled`() = runTest {
        val onNotifiableEventsReceived = lambdaRecorder<List<NotifiableEvent>, Unit> {}
        val handleIncomingCallLambda = lambdaRecorder<
            CallData,
            EventId,
            UserId,
            String?,
            String?,
            String?,
            String,
            String?,
            Unit,
            > { _, _, _, _, _, _, _, _ -> }
        val elementCallEntryPoint = FakeElementCallEntryPoint(handleIncomingCallResult = handleIncomingCallLambda)
        val onPushReceivedResult = lambdaRecorder<String, EventId?, RoomId?, SessionId?, Boolean, Boolean, String?, Unit> { _, _, _, _, _, _, _ -> }
        val pushHistoryService = FakePushHistoryService(
            onPushReceivedResult = onPushReceivedResult,
        )
        val processor = createDefaultNotificationResultProcessor(
            elementCallEntryPoint = elementCallEntryPoint,
            onNotifiableEventsReceived = onNotifiableEventsReceived,
            pushHistoryService = pushHistoryService,
        )

        runningProcessor(processor) {
            processor.emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableCallEvent()))))
        }

        advanceTimeBy(300.milliseconds)

        handleIncomingCallLambda.assertions().isCalledOnce()
        onNotifiableEventsReceived.assertions().isNeverCalled()
        onPushReceivedResult.assertions().isCalledOnce()
    }

    @Test
    fun `when a redaction is received, the onRedactedEventReceived is informed`() = runTest {
        val aRedaction = ResolvedPushEvent.Redaction(
            sessionId = A_SESSION_ID,
            roomId = A_ROOM_ID,
            redactedEventId = AN_EVENT_ID_2,
            reason = null
        )
        val onRedactedEventReceived = lambdaRecorder<List<ResolvedPushEvent.Redaction>, Unit> { }
        val onPushReceivedResult = lambdaRecorder<String, EventId?, RoomId?, SessionId?, Boolean, Boolean, String?, Unit> { _, _, _, _, _, _, _ -> }
        val pushHistoryService = FakePushHistoryService(
            onPushReceivedResult = onPushReceivedResult,
        )
        val processor = createDefaultNotificationResultProcessor(
            onRedactedEventReceived = onRedactedEventReceived,
            pushHistoryService = pushHistoryService,
        )

        runningProcessor(processor) {
            emit(mapOf(aPushRequest() to Result.success(aRedaction)))
        }

        advanceTimeBy(300.milliseconds)

        onRedactedEventReceived.assertions().isCalledOnce()
            .with(value(listOf(aRedaction)))
        onPushReceivedResult.assertions()
            .isCalledOnce()
    }

    @Test
    fun `when receiving a fallback event, we notify the push history service about it not being resolved`() = runTest {
        val aNotifiableFallbackEvent = aFallbackNotifiableEvent()
        val onNotifiableEventsReceived = lambdaRecorder<List<NotifiableEvent>, Unit> {}
        var receivedFallbackEvent = false
        val onPushReceivedResult =
            lambdaRecorder<String, EventId?, RoomId?, SessionId?, Boolean, Boolean, String?, Unit> { _, _, _, _, isResolved, _, comment ->
                receivedFallbackEvent = !isResolved && comment == "Unable to resolve event: ${aNotifiableFallbackEvent.cause}"
            }
        val pushHistoryService = FakePushHistoryService(
            onPushReceivedResult = onPushReceivedResult,
        )

        val processor = createDefaultNotificationResultProcessor(
            onNotifiableEventsReceived = onNotifiableEventsReceived,
            pushHistoryService = pushHistoryService,
        )

        runningProcessor(processor) {
            emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableFallbackEvent))))
        }

        advanceTimeBy(300.milliseconds)

        // AGENT-PLATFORM: what can't be read shows nothing (A13 § 9.1); the history still says so
        onNotifiableEventsReceived.assertions().isNeverCalled()

        assertThat(receivedFallbackEvent).isTrue()
    }

    // AGENT-PLATFORM: no «You have new messages» for what can't be read (A13 § 9.1); the banner and the history stay
    @Test
    fun `when an event cannot be resolved, nothing is shown`() = runTest {
        val onNotifiableEventsReceived = lambdaRecorder<List<NotifiableEvent>, Unit> {}
        val reasons = mutableListOf<String?>()
        val showBanner = lambdaRecorder<Unit> {}
        val processor = createDefaultNotificationResultProcessor(
            mutableBatteryOptimizationStore = FakeMutableBatteryOptimizationStore(showBatteryOptimizationBannerResult = showBanner),
            pushHistoryService = FakePushHistoryService(
                onPushReceivedResult = { _, _, _, _, _, _, comment -> reasons += comment },
            ),
            onNotifiableEventsReceived = onNotifiableEventsReceived,
        )

        runningProcessor(processor) {
            emit( // AGENT-PLATFORM
                mapOf(
                    aPushRequest() to Result.failure(NotificationResolverException.UnknownError("Unable to resolve event")),
                    aPushRequest(eventId = AN_EVENT_ID_2) to Result.failure(NotificationResolverException.EventNotFound),
                )
            )
        }
        advanceTimeBy(300.milliseconds)

        onNotifiableEventsReceived.assertions().isNeverCalled()
        showBanner.assertions().isCalledExactly(2)
        assertThat(reasons).containsExactly(
            "Unable to resolve event: Unknown error: Unable to resolve event - Not shown",
            "Unable to resolve event: Event not found - Not shown",
        )
    }

    // AGENT-PLATFORM: the one rule for a Matrix push, through the processor (A13 § 9): signed in and not signing out, readable, a kind
    // that is shown, the room not on screen; generic words with the app PIN; a ring rings with notifications off
    @Test
    fun `a Matrix push is shown exactly as the rule says`() = runTest {
        val message = aNotifiableMessageEvent()
        val signedOut = aSpiralMatrixPushGate(sessionStore = InMemorySessionStore())
        val signingOut = aSpiralMatrixPushGate(signOutState = SpiralSignOutState { it == A_SESSION_ID })
        val roomOnScreen = aSpiralMatrixPushGate(
            appNavigationStateService = FakeAppNavigationStateService(anAppNavigationState(aNavigationState(A_SESSION_ID, A_ROOM_ID))),
        )
        val off = FakeUserPushStore().apply { setNotificationEnabledForDevice(false) }
        val switchedOff = aSpiralMatrixPushGate(userPushStoreFactory = FakeUserPushStoreFactory { off })
        val pin = aSpiralMatrixPushGate(lockScreenService = FakeLockScreenService().apply { setIsPinSetup(true) })
        val filtered = Result.failure<ResolvedPushEvent>(NotificationResolverException.EventFilteredOut)
        val cases = listOf(
            Triple(aSpiralMatrixPushGate(), Result.success<ResolvedPushEvent>(ResolvedPushEvent.Event(message)), listOf<NotifiableEvent>(message)),
            Triple(aSpiralMatrixPushGate(), filtered, emptyList()),
            Triple(signedOut, Result.success(ResolvedPushEvent.Event(message)), emptyList()),
            Triple(signingOut, Result.success(ResolvedPushEvent.Event(message)), emptyList()),
            Triple(roomOnScreen, Result.success(ResolvedPushEvent.Event(message)), emptyList()),
            Triple(switchedOff, Result.success(ResolvedPushEvent.Event(message)), emptyList()),
            // The event itself, for the drawer to judge what is on screen, and the word that it must be generic
            Triple(pin, Result.success(ResolvedPushEvent.Event(message)), listOf(message)),
        )
        for ((index, case) in cases.withIndex()) {
            val (gate, result, expected) = case
            val shown = mutableListOf<NotifiableEvent>()
            val received = FakeOnNotifiableEventReceived { shown += it }
            val processor = createDefaultNotificationResultProcessor(
                mutableBatteryOptimizationStore = FakeMutableBatteryOptimizationStore(showBatteryOptimizationBannerResult = {}),
                pushHistoryService = FakePushHistoryService(onPushReceivedResult = { _, _, _, _, _, _, _ -> }),
                spiralMatrixPushGate = gate,
                onNotifiableEventReceived = received,
            )
            runningProcessor(processor) { emit(mapOf(aPushRequest() to result)) } // AGENT-PLATFORM
            advanceTimeBy(300.milliseconds)
            assertWithMessage("case $index").that(shown).containsExactlyElementsIn(expected)
            if (expected.isNotEmpty()) assertWithMessage("generic $index").that(received.lastGeneric).isEqualTo(gate === pin)
        }
    }

    // AGENT-PLATFORM: with the PIN and the app in front on the chat list, a message is shown as the count (A13 § 9; AD37)
    @Test
    fun `with the PIN on and the chat list in front, a message shows as the generic count`() = runTest {
        val createFallback = lambdaRecorder<Notification?, NotificationAccountParams, List<FallbackNotifiableEvent>, Notification> { _, _, _ -> Notification() }
        val front = FakeAppNavigationStateService(anAppNavigationState(aNavigationState(A_SESSION_ID)))
        val lock = FakeLockScreenService().apply { setIsPinSetup(true) }
        val drawer = createDefaultNotificationDrawerManager(
            appNavigationStateService = front,
            notificationCreator = FakeNotificationCreator(createFallbackNotificationResult = createFallback),
            lockScreenService = lock,
        )
        val processor = createDefaultNotificationResultProcessor(
            pushHistoryService = FakePushHistoryService(onPushReceivedResult = { _, _, _, _, _, _, _ -> }),
            spiralMatrixPushGate = aSpiralMatrixPushGate(appNavigationStateService = front, lockScreenService = lock),
            onNotifiableEventReceived = DefaultOnNotifiableEventReceived(drawer, backgroundScope),
        )
        runningProcessor(processor) { emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableMessageEvent())))) }
        advanceTimeBy(300.milliseconds)
        runCurrent() // AGENT-PLATFORM
        createFallback.assertions().isCalledOnce()
    }

    // AGENT-PLATFORM: a sign-out that began after the rule was asked: the ring isn't handed over
    @Test
    fun `a ring is not handed over when its account began to sign out since the rule was asked`() = runTest {
        for (ending in listOf(false, true)) {
            val handleIncomingCall = lambdaRecorder<CallData, EventId, UserId, String?, String?, String?, String, String?, Unit> { _, _, _, _, _, _, _, _ -> }
            val processor = createDefaultNotificationResultProcessor(
                pushHistoryService = FakePushHistoryService(onPushReceivedResult = { _, _, _, _, _, _, _ -> }),
                elementCallEntryPoint = FakeElementCallEntryPoint(handleIncomingCallResult = handleIncomingCall),
                spiralMatrixPushGate = FakeSpiralMatrixPushGate(isEndingResult = { ending }),
            )
            runningProcessor(processor) { emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableCallEvent())))) }
            advanceTimeBy(300.milliseconds)
            if (ending) handleIncomingCall.assertions().isNeverCalled() else handleIncomingCall.assertions().isCalledOnce()
        }
    }

    @Test
    fun `a ring rings with notifications switched off, but never for an account that signs out`() = runTest {
        val off = FakeUserPushStore().apply { setNotificationEnabledForDevice(false) }
        for (signingOut in listOf(false, true)) {
            val handleIncomingCall = lambdaRecorder<CallData, EventId, UserId, String?, String?, String?, String, String?, Unit> { _, _, _, _, _, _, _, _ -> }
            val processor = createDefaultNotificationResultProcessor(
                pushHistoryService = FakePushHistoryService(onPushReceivedResult = { _, _, _, _, _, _, _ -> }),
                elementCallEntryPoint = FakeElementCallEntryPoint(handleIncomingCallResult = handleIncomingCall),
                spiralMatrixPushGate = aSpiralMatrixPushGate(
                    signOutState = SpiralSignOutState { signingOut },
                    userPushStoreFactory = FakeUserPushStoreFactory { off },
                ),
            )
            runningProcessor(processor) { emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableCallEvent())))) } // AGENT-PLATFORM
            advanceTimeBy(300.milliseconds)
            if (signingOut) handleIncomingCall.assertions().isNeverCalled() else handleIncomingCall.assertions().isCalledOnce()
        }
    }

    @Test
    fun `emit starts the processing if needed and only returns once the results have been processed`() = runTest {
        val onNotifiableEventsReceived = lambdaRecorder<List<NotifiableEvent>, Unit> {}
        val processor = createDefaultNotificationResultProcessor(
            pushHistoryService = FakePushHistoryService(onPushReceivedResult = { _, _, _, _, _, _, _ -> }),
            onNotifiableEventsReceived = onNotifiableEventsReceived,
        )

        // No call to start(): the worker may run in a process where no push has been received yet
        processor.emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableMessageEvent()))))

        // No runCurrent(): the results must already have been processed when emit returns
        onNotifiableEventsReceived.assertions().isCalledOnce()

        processor.stop()
    }

    @Test
    fun `a failing batch does not prevent later batches from being processed`() = runTest {
        var pushHistoryCalls = 0
        val pushHistoryService = FakePushHistoryService(
            onPushReceivedResult = { _, _, _, _, _, _, _ ->
                pushHistoryCalls++
                if (pushHistoryCalls == 1) error("boom")
            },
        )
        val onNotifiableEventsReceived = lambdaRecorder<List<NotifiableEvent>, Unit> {}
        val processor = createDefaultNotificationResultProcessor(
            pushHistoryService = pushHistoryService,
            onNotifiableEventsReceived = onNotifiableEventsReceived,
        )

        runningProcessor(processor) {
            // Processing the first batch throws, but emit must still return and the collector must survive
            emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableMessageEvent()))))
            emit(mapOf(aPushRequest() to Result.success(ResolvedPushEvent.Event(aNotifiableMessageEvent()))))
        }

        // Only the second batch made it to the notification drawer
        onNotifiableEventsReceived.assertions().isCalledOnce()
    }

    private suspend fun TestScope.runningProcessor(processor: NotificationResultProcessor, block: suspend NotificationResultProcessor.() -> Unit) {
        processor.start()

        runCurrent()

        block(processor)

        runCurrent()

        processor.stop()
    }

    private fun TestScope.createDefaultNotificationResultProcessor(
        pushHistoryService: FakePushHistoryService = FakePushHistoryService(),
        mutableBatteryOptimizationStore: FakeMutableBatteryOptimizationStore = FakeMutableBatteryOptimizationStore(),
        // AGENT-PLATFORM: the real rule over fakes: a signed-in account, nothing on screen, no PIN
        spiralMatrixPushGate: SpiralMatrixPushGate = aSpiralMatrixPushGate(),
        onRedactedEventReceived: (List<ResolvedPushEvent.Redaction>) -> Unit = {},
        onNotifiableEventsReceived: (List<NotifiableEvent>) -> Unit = {},
        onNotifiableEventReceived: OnNotifiableEventReceived = FakeOnNotifiableEventReceived(onNotifiableEventsReceived), // AGENT-PLATFORM
        elementCallEntryPoint: FakeElementCallEntryPoint = FakeElementCallEntryPoint(),
        notificationChannels: FakeNotificationChannels = FakeNotificationChannels(),
        spiralNotificationChannels: SpiralNotificationChannels = SpiralNotificationChannels {}, // AGENT-PLATFORM
        coroutineScope: CoroutineScope = backgroundScope,
    ) = DefaultNotificationResultProcessor(
        pushHistoryService = pushHistoryService,
        batteryOptimizationStore = mutableBatteryOptimizationStore,
        spiralMatrixPushGate = spiralMatrixPushGate, // AGENT-PLATFORM
        onRedactedEventReceived = FakeOnRedactedEventReceived(onRedactedEventReceived),
        onNotifiableEventReceived = onNotifiableEventReceived, // AGENT-PLATFORM
        elementCallEntryPoint = elementCallEntryPoint,
        notificationChannels = notificationChannels,
        spiralNotificationChannels = spiralNotificationChannels, // AGENT-PLATFORM
        coroutineScope = coroutineScope,
    )
}
