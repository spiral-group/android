/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.pushproviders.firebase

import android.os.Bundle
import com.google.common.truth.Truth.assertThat
import com.google.firebase.messaging.RemoteMessage
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SECRET
import io.element.android.libraries.push.test.push.FakeFetchPushForegroundServiceManager
import io.element.android.libraries.push.test.test.FakePushHandler
import io.element.android.libraries.pushproviders.api.PushData
import io.element.android.libraries.pushproviders.api.PushHandler
import io.element.android.libraries.spiralpush.api.SpiralPushReceiver
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class VectorFirebaseMessagingServiceTest : RobolectricTest() {
    @Test
    fun `test receiving invalid data`() = runTest {
        val lambda = lambdaRecorder<String, String, Unit> { _, _ -> }
        val vectorFirebaseMessagingService = createVectorFirebaseMessagingService(
            pushHandler = FakePushHandler(handleInvalidResult = lambda)
        )
        vectorFirebaseMessagingService.onMessageReceived(
            message = RemoteMessage(
                Bundle().apply {
                    putString("a", "A")
                    putString("b", "B")
                }
            )
        )
        runCurrent()
        lambda.assertions().isCalledOnce()
            .with(
                value(FirebaseConfig.NAME),
                // AGENT-PLATFORM: keys only (A13 § 4.4); was "a: A\nb: B"
                value("a, b"),
            )
    }

    @Test
    fun `a claimed push goes to Spiral's receiver only`() = runTest {
        val receive = lambdaRecorder<Map<String, String?>, String, Unit> { _, _ -> }
        val lock = lambdaRecorder<Boolean> { true }
        val handle = lambdaRecorder<PushData, String, Boolean> { _, _ -> true }
        val handleInvalid = lambdaRecorder<String, String, Unit> { _, _ -> }
        val spiralPushReceiver = FakeSpiralPushReceiver(claimsResult = { true }, receiveResult = receive)
        val service = createVectorFirebaseMessagingService(
            pushHandler = FakePushHandler(handleResult = handle, handleInvalidResult = handleInvalid),
            pushHandlingWakeLock = FakeFetchPushForegroundServiceManager(lock = lock),
            spiralPushReceiver = spiralPushReceiver,
        )
        // A direct push with cs, event_id and room_id would pass upstream's parser as a Matrix push (W1 § 1.2)
        val data = mapOf(
            "spiral_kind" to "approval",
            "spiral_id" to "a1",
            "event_id" to "\$spiral-a1",
            "room_id" to "!spiral-approval:spiral.internal",
            "cs" to A_SECRET,
            "google.priority" to "high",
        )
        service.onMessageReceived(
            RemoteMessage(
                Bundle().apply {
                    data.forEach { (k, v) -> putString(k, v) }
                    putLong("google.sent_time", 1_234L)
                }
            )
        )
        advanceUntilIdle()
        receive.assertions().isCalledOnce().with(value(data - "google.priority"), value(FirebaseConfig.NAME))
        // When Firebase says it was sent: an approval more than a day old gets no buttons (W1 § 8)
        assertThat(spiralPushReceiver.sentAts).containsExactly(1_234L)
        lock.assertions().isNeverCalled()
        handle.assertions().isNeverCalled()
        handleInvalid.assertions().isNeverCalled()
    }

    @Test
    fun `a malformed id is invalid data, not a crash`() = runTest {
        val handleInvalid = lambdaRecorder<String, String, Unit> { _, _ -> }
        val service = createVectorFirebaseMessagingService(
            pushHandler = FakePushHandler(handleInvalidResult = handleInvalid),
        )
        service.onMessageReceived(
            RemoteMessage(
                Bundle().apply {
                    putString("event_id", "not an event id")
                    putString("room_id", "not a room id")
                    putString("cs", A_SECRET)
                }
            )
        )
        advanceUntilIdle()
        handleInvalid.assertions().isCalledOnce().with(value(FirebaseConfig.NAME), value("cs, event_id, room_id"))
    }

    @Test
    fun `firebase dropping messages is told to Spiral's receiver`() = runTest {
        val deleted = lambdaRecorder<Unit> { }
        val service = createVectorFirebaseMessagingService(spiralPushReceiver = FakeSpiralPushReceiver(onDeletedMessagesResult = deleted))
        service.onDeletedMessages()
        advanceUntilIdle()
        deleted.assertions().isCalledOnce()
    }

    @Test
    fun `test receiving valid data`() = runTest {
        val lambda = lambdaRecorder<PushData, String, Boolean> { _, _ -> true }
        val vectorFirebaseMessagingService = createVectorFirebaseMessagingService(
            pushHandler = FakePushHandler(handleResult = lambda)
        )
        vectorFirebaseMessagingService.onMessageReceived(
            message = RemoteMessage(
                Bundle().apply {
                    putString("event_id", AN_EVENT_ID.value)
                    putString("room_id", A_ROOM_ID.value)
                    putString("cs", A_SECRET)
                },
            )
        )
        advanceUntilIdle()
        lambda.assertions()
            .isCalledOnce()
            .with(
                value(PushData(AN_EVENT_ID, A_ROOM_ID, null, A_SECRET)),
                value(FirebaseConfig.NAME)
            )
    }

    @Test
    fun `test pushHandler returning true locks and does not unlock the wakelock so it continues running`() = runTest {
        val lockLambda = lambdaRecorder<Boolean> { true }
        val unlockLambda = lambdaRecorder<Boolean> { true }
        val vectorFirebaseMessagingService = createVectorFirebaseMessagingService(
            pushHandler = FakePushHandler(handleResult = { _, _ -> true }),
            pushHandlingWakeLock = FakeFetchPushForegroundServiceManager(
                lock = lockLambda,
                unlock = unlockLambda
            )
        )
        vectorFirebaseMessagingService.onMessageReceived(
            message = RemoteMessage(
                Bundle().apply {
                    putString("event_id", AN_EVENT_ID.value)
                    putString("room_id", A_ROOM_ID.value)
                    putString("cs", A_SECRET)
                    putString("google.priority", "high")
                },
            )
        )

        // The wakelock should be locked but not unlocked
        lockLambda.assertions().isCalledOnce()
        unlockLambda.assertions().isNeverCalled()

        advanceUntilIdle()

        // After handling the push, the wakelock should still not be unlocked
        unlockLambda.assertions().isNeverCalled()
    }

    @Test
    fun `test pushHandler returning false locks and unlocks the wakelock early`() = runTest {
        val lockLambda = lambdaRecorder<Boolean> { true }
        val unlockLambda = lambdaRecorder<Boolean> { true }
        val vectorFirebaseMessagingService = createVectorFirebaseMessagingService(
            pushHandler = FakePushHandler(handleResult = { _, _ -> false }),
            pushHandlingWakeLock = FakeFetchPushForegroundServiceManager(
                lock = lockLambda,
                unlock = unlockLambda
            )
        )
        vectorFirebaseMessagingService.onMessageReceived(
            message = RemoteMessage(
                Bundle().apply {
                    putString("event_id", AN_EVENT_ID.value)
                    putString("room_id", A_ROOM_ID.value)
                    putString("cs", A_SECRET)
                    putString("google.priority", "high")
                },
            )
        )

        // The wakelock should be locked but not unlocked
        lockLambda.assertions().isCalledOnce()
        unlockLambda.assertions().isNeverCalled()

        advanceUntilIdle()

        // After handling the push, the wakelock should be unlocked
        unlockLambda.assertions().isCalledOnce()
    }

    @Test
    fun `test pushHandler with a remote message with normal priority won't lock the wakelock`() = runTest {
        val lockLambda = lambdaRecorder<Boolean> { true }
        val unlockLambda = lambdaRecorder<Boolean> { true }
        val vectorFirebaseMessagingService = createVectorFirebaseMessagingService(
            pushHandler = FakePushHandler(handleResult = { _, _ -> false }),
            pushHandlingWakeLock = FakeFetchPushForegroundServiceManager(
                lock = lockLambda,
                unlock = unlockLambda
            )
        )
        vectorFirebaseMessagingService.onMessageReceived(
            message = RemoteMessage(
                Bundle().apply {
                    putString("event_id", AN_EVENT_ID.value)
                    putString("room_id", A_ROOM_ID.value)
                    putString("cs", A_SECRET)
                    putString("google.priority", "normal")
                },
            )
        )

        // The wakelock should not be locked
        lockLambda.assertions().isNeverCalled()
        unlockLambda.assertions().isNeverCalled()
    }

    @Test
    fun `test new token is forwarded to the handler`() = runTest {
        val lambda = lambdaRecorder<String, Unit> { }
        val vectorFirebaseMessagingService = createVectorFirebaseMessagingService(
            firebaseNewInstallationIdHandler = FakeFirebaseNewInstallationIdHandler(handleResult = lambda)
        )
        vectorFirebaseMessagingService.onRegistered("installationId")
        advanceUntilIdle()
        lambda.assertions()
            .isCalledOnce()
            .with(value("installationId"))
    }

    private fun TestScope.createVectorFirebaseMessagingService(
        firebaseNewInstallationIdHandler: FirebaseNewInstallationIdHandler = FakeFirebaseNewInstallationIdHandler(),
        pushHandler: PushHandler = FakePushHandler(),
        pushHandlingWakeLock: FakeFetchPushForegroundServiceManager = FakeFetchPushForegroundServiceManager(),
        spiralPushReceiver: SpiralPushReceiver = FakeSpiralPushReceiver(), // AGENT-PLATFORM
    ): VectorFirebaseMessagingService {
        return VectorFirebaseMessagingService().apply {
            this.firebaseNewInstallationIdHandler = firebaseNewInstallationIdHandler
            this.pushParser = FirebasePushParser()
            this.pushHandler = pushHandler
            this.coroutineScope = this@createVectorFirebaseMessagingService
            this.fetchPushForegroundServiceManager = pushHandlingWakeLock
            this.spiralPushReceiver = spiralPushReceiver // AGENT-PLATFORM
        }
    }
}
