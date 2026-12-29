/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinConfiguration
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinException
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcLeaveReason
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiMatrixRtcSession
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoom
import io.element.android.libraries.matrix.impl.spiral.rtc.RustSpiralRtcSession
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_DEVICE_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import org.matrix.rustcomponents.sdk.MatrixRtcCallIntent
import org.matrix.rustcomponents.sdk.MatrixRtcEncryptionKey
import org.matrix.rustcomponents.sdk.MatrixRtcJoinConfiguration
import org.matrix.rustcomponents.sdk.MatrixRtcJoinException
import org.matrix.rustcomponents.sdk.MatrixRtcLeaveReason
import org.matrix.rustcomponents.sdk.MatrixRtcMembership
import org.matrix.rustcomponents.sdk.MatrixRtcNotificationType
import org.matrix.rustcomponents.sdk.MatrixRtcSessionUpdate
import org.matrix.rustcomponents.sdk.MatrixRtcTransportCredentials
import org.matrix.rustcomponents.sdk.SpiralVerifiedUserProblem
import kotlin.time.Duration.Companion.seconds
import org.matrix.rustcomponents.sdk.ClientException as RustClientException

@OptIn(ExperimentalCoroutinesApi::class)
class RustSpiralRtcSessionTest {
    @Test
    fun `updates sent before anyone collects come later, in order`() = runTest {
        val inner = FakeFfiMatrixRtcSession()
        val sut = createRustSpiralRtcSession(inner)
        inner.emit(MatrixRtcSessionUpdate.MembershipsChanged(listOf(MatrixRtcMembership(A_USER_ID.value, A_DEVICE_ID.value, "id", "uk"))))
        inner.emit(MatrixRtcSessionUpdate.OwnEncryptionKeyChanged(MatrixRtcEncryptionKey("me", 255u, byteArrayOf(1, 2))))
        inner.emit(MatrixRtcSessionUpdate.EncryptionKeyReceived(MatrixRtcEncryptionKey("you", 0u, byteArrayOf(3))))
        sut.updates.test {
            assertThat(awaitItem()).isEqualTo(SpiralRtcUpdate.MembershipsChanged(listOf(SpiralRtcMembership(A_USER_ID, A_DEVICE_ID, "id", "uk"))))
            assertThat(awaitItem()).isEqualTo(SpiralRtcUpdate.OwnEncryptionKeyChanged(SpiralRtcKey("me", 255, byteArrayOf(1, 2))))
            assertThat(awaitItem()).isEqualTo(SpiralRtcUpdate.EncryptionKeyReceived(SpiralRtcKey("you", 0, byteArrayOf(3))))
            inner.emit(MatrixRtcSessionUpdate.Ended(MatrixRtcLeaveReason.USER_HUNG_UP))
            assertThat(awaitItem()).isEqualTo(SpiralRtcUpdate.Ended(SpiralRtcLeaveReason.USER_HUNG_UP))
            inner.emit(MatrixRtcSessionUpdate.Ended(MatrixRtcLeaveReason.ERROR))
            assertThat(awaitItem()).isEqualTo(SpiralRtcUpdate.Ended(SpiralRtcLeaveReason.ERROR))
            sut.close()
            awaitComplete()
        }
    }

    @Test
    fun `a slow collector loses no key`() = runTest {
        val inner = FakeFfiMatrixRtcSession()
        val sut = createRustSpiralRtcSession(inner)
        repeat(1000) { inner.emit(MatrixRtcSessionUpdate.EncryptionKeyReceived(MatrixRtcEncryptionKey("$it", 0u, byteArrayOf()))) }
        sut.updates.test {
            repeat(1000) { assertThat(awaitItem()).isEqualTo(SpiralRtcUpdate.EncryptionKeyReceived(SpiralRtcKey("$it", 0, byteArrayOf()))) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `close frees everything once, and a late update is ignored`() = runTest {
        val cancel = lambdaRecorder<Unit> { }
        val destroy = lambdaRecorder<Unit> { }
        val inner = FakeFfiMatrixRtcSession(cancelResult = cancel, destroyResult = destroy)
        val sut = createRustSpiralRtcSession(inner)
        sut.close()
        sut.close()
        inner.emit(MatrixRtcSessionUpdate.Ended(MatrixRtcLeaveReason.ERROR))
        advanceUntilIdle()
        cancel.assertions().isCalledOnce()
        destroy.assertions().isCalledOnce()
        sut.updates.test { awaitComplete() }
    }

    @Test
    fun `the join configuration is mapped`() = runTest {
        val join = lambdaRecorder<MatrixRtcJoinConfiguration, Unit> { }
        val sut = createRustSpiralRtcSession(FakeFfiMatrixRtcSession(joinResult = join))
        assertThat(sut.join(SpiralRtcJoinConfiguration(true, RtcNotificationType.RING, CallIntent.VIDEO, "zh-Hans")).isSuccess).isTrue()
        assertThat(sut.join(SpiralRtcJoinConfiguration(false, RtcNotificationType.NOTIFY, CallIntent.AUDIO)).isSuccess).isTrue()
        assertThat(sut.join(SpiralRtcJoinConfiguration(true, null, null)).isSuccess).isTrue()
        val fourHours = 14_400_000uL
        join.assertions().isCalledExactly(3).withSequence(
            listOf(value(MatrixRtcJoinConfiguration(fourHours, true, MatrixRtcNotificationType.RING, MatrixRtcCallIntent.VIDEO, "zh-Hans"))),
            listOf(value(MatrixRtcJoinConfiguration(fourHours, false, MatrixRtcNotificationType.NOTIFICATION, MatrixRtcCallIntent.AUDIO, null))),
            listOf(value(MatrixRtcJoinConfiguration(fourHours, true, null, null, null))),
        )
    }

    @Test
    fun `the calls are passed on and their answers mapped`() = runTest {
        val intent = lambdaRecorder<MatrixRtcCallIntent, Unit> { }
        val language = lambdaRecorder<String?, Unit> { }
        val leave = lambdaRecorder<Unit> { }
        val sut = createRustSpiralRtcSession(
            FakeFfiMatrixRtcSession(
                isJoinedResult = { true },
                leaveResult = leave,
                rtcNotificationEventIdResult = { AN_EVENT_ID.value },
                updateCallIntentResult = intent,
                updateLanguageResult = language,
                transportCredentialsResult = { MatrixRtcTransportCredentials("wss://sfu", "token", "id") },
                membershipsResult = { listOf(MatrixRtcMembership(A_USER_ID.value, A_DEVICE_ID.value, "id", null)) },
            )
        )
        assertThat(sut.ownIdentity).isEqualTo("@alice:server.org:DEVICE")
        assertThat(sut.isJoined()).isEqualTo(Result.success(true))
        assertThat(sut.notificationEventId()).isEqualTo(Result.success(AN_EVENT_ID))
        assertThat(sut.transportCredentials()).isEqualTo(Result.success(SpiralRtcCredentials("wss://sfu", "token", "id")))
        assertThat(sut.memberships()).isEqualTo(Result.success(listOf(SpiralRtcMembership(A_USER_ID, A_DEVICE_ID, "id", null))))
        assertThat(sut.updateCallIntent(CallIntent.AUDIO).isSuccess).isTrue()
        assertThat(sut.updateLanguage(null).isSuccess).isTrue()
        assertThat(sut.leave().isSuccess).isTrue()
        intent.assertions().isCalledOnce().with(value(MatrixRtcCallIntent.AUDIO))
        language.assertions().isCalledOnce().with(value(null))
        leave.assertions().isCalledOnce()
    }

    @Test
    fun `a failure is a failure, not an empty call`() = runTest {
        val sut = createRustSpiralRtcSession(
            FakeFfiMatrixRtcSession(
                leaveResult = { throw RustClientException.Generic("offline", null) },
                membershipsResult = { throw RustClientException.Generic("unknown", null) },
                isJoinedResult = { error("destroyed") },
            )
        )
        assertThat(sut.leave().exceptionOrNull()).isInstanceOf(ClientException.Generic::class.java)
        assertThat(sut.memberships().exceptionOrNull()).isInstanceOf(ClientException.Generic::class.java)
        assertThat(sut.isJoined().exceptionOrNull()).isInstanceOf(ClientException.Other::class.java)
    }

    @Test
    fun `a room gives a session, or says why not`() = runTest {
        val inner = FakeFfiMatrixRtcSession()
        val sut = RustSpiralRoom(FakeFfiRoom(matrixRtcSessionLambda = { inner }), testCoroutineDispatchers().io)
        assertThat(sut.createRtcSession().getOrThrow().ownIdentity).isEqualTo(inner.ownIdentity())
        val failing = RustSpiralRoom(
            FakeFfiRoom(matrixRtcSessionLambda = { throw RustClientException.Generic("no", null) }),
            testCoroutineDispatchers().io,
        )
        assertThat(failing.createRtcSession().exceptionOrNull()).isInstanceOf(ClientException.Generic::class.java)
    }

    @Test
    fun `a leave goes on when the caller stops waiting`() = runTest {
        val leave = CompletableDeferred<Unit>()
        var hasLeft = false
        val destroy = lambdaRecorder<Unit> { }
        val inner = FakeFfiMatrixRtcSession(
            leaveResult = {
                leave.await()
                hasLeft = true
            },
            destroyResult = destroy,
        )
        val sut = createRustSpiralRtcSession(inner)
        assertThat(withTimeoutOrNull(4.seconds) { sut.leave() }).isNull()
        // The session isn't freed under the leave either
        sut.close()
        runCurrent()
        destroy.assertions().isNeverCalled()
        leave.complete(Unit)
        advanceUntilIdle()
        assertThat(hasLeft).isTrue()
        destroy.assertions().isCalledOnce()
    }

    @Test
    fun `the other changes of the membership go on too`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val done = mutableListOf<String>()
        val sut = createRustSpiralRtcSession(
            FakeFfiMatrixRtcSession(
                updateCallIntentResult = {
                    gate.await()
                    done.add("intent")
                },
                updateLanguageResult = {
                    gate.await()
                    done.add("language")
                },
            )
        )
        assertThat(withTimeoutOrNull(1.seconds) { sut.updateCallIntent(CallIntent.AUDIO) }).isNull()
        assertThat(withTimeoutOrNull(1.seconds) { sut.updateLanguage("uk") }).isNull()
        gate.complete(Unit)
        advanceUntilIdle()
        assertThat(done).containsExactly("intent", "language")
    }

    @Test
    fun `a caller that stops waiting for the join cancels it, and the session still leaves and frees on close`() = runTest {
        val calls = mutableListOf<String>()
        val sut = createRustSpiralRtcSession(
            FakeFfiMatrixRtcSession(
                joinResult = {
                    calls.add("join")
                    try {
                        awaitCancellation()
                    } finally {
                        calls.add("join cancelled")
                    }
                },
                leaveResult = { calls.add("leave") },
                destroyResult = { calls.add("destroy") },
            )
        )
        assertThat(withTimeoutOrNull(40.seconds) { sut.join(SpiralRtcJoinConfiguration(true, null, null)) }).isNull()
        advanceUntilIdle()
        // The SDK undoes a cancelled join itself
        assertThat(calls).containsExactly("join", "join cancelled").inOrder()
        sut.close()
        advanceUntilIdle()
        assertThat(calls).containsExactly("join", "join cancelled", "leave", "destroy").inOrder()
    }

    @Test
    fun `the join's bounded failures are the app's, any other a client failure`() = runTest {
        suspend fun failure(exception: Exception) = createRustSpiralRtcSession(
            FakeFfiMatrixRtcSession(joinResult = { throw exception })
        ).join(SpiralRtcJoinConfiguration(true, RtcNotificationType.RING, null)).exceptionOrNull()

        assertThat(failure(MatrixRtcJoinException.MembersUnavailable())).isInstanceOf(SpiralRtcJoinException.MembersUnavailable::class.java)
        assertThat(failure(MatrixRtcJoinException.TimedOut())).isInstanceOf(SpiralRtcJoinException.TimedOut::class.java)
        assertThat(failure(MatrixRtcJoinException.RingKeyShareFailed())).isInstanceOf(SpiralRtcJoinException.RingKeysNotShared::class.java)
        // The SDK names one person: a changed identity, or that person's unsigned devices
        val identity = SpiralVerifiedUserProblem(changedIdentityUsers = listOf("@ann:spiral.md"), unsignedDevices = emptyMap())
        val reset = failure(MatrixRtcJoinException.RingRefused(identity)) as SpiralRtcJoinException.RingRefused
        assertThat(reset.userId).isEqualTo(UserId("@ann:spiral.md"))
        assertThat(reset.insecureDevices).isNull()
        assertThat(reset.toString()).doesNotContain("spiral.md")
        val device = SpiralVerifiedUserProblem(changedIdentityUsers = emptyList(), unsignedDevices = mapOf("@zoe:spiral.md" to listOf("NEW", "TWO")))
        val unsigned = failure(MatrixRtcJoinException.RingRefused(device)) as SpiralRtcJoinException.RingRefused
        assertThat(unsigned.userId).isEqualTo(UserId("@zoe:spiral.md"))
        assertThat(unsigned.insecureDevices).containsExactly(DeviceId("NEW"), DeviceId("TWO")).inOrder()
        assertThat(unsigned.toString()).doesNotContain("spiral.md")
        // A refusal that names nobody has nothing to decide
        val nobody = SpiralVerifiedUserProblem(changedIdentityUsers = emptyList(), unsignedDevices = emptyMap())
        assertThat(failure(MatrixRtcJoinException.RingRefused(nobody))).isInstanceOf(SpiralRtcJoinException.RingKeysNotShared::class.java)
        val client = failure(MatrixRtcJoinException.Client(RustClientException.Generic("rejected", null)))
        assertThat(client).isInstanceOf(ClientException.Generic::class.java)
        assertThat(failure(RustClientException.Generic("offline", null))).isInstanceOf(ClientException.Generic::class.java)
    }

    @Test
    fun `closing during a join leaves at once, and not again when it ends`() = runTest {
        val calls = mutableListOf<String>()
        val join = CompletableDeferred<Unit>()
        val sut = createRustSpiralRtcSession(aRecordingSession(calls, join))
        val result = async { sut.join(SpiralRtcJoinConfiguration(true, null, null)) }
        advanceUntilIdle()
        sut.close()
        advanceUntilIdle()
        // Rust undoes its join once it is told of the leave. A leave after the join could end a redial.
        assertThat(calls).containsExactly("join", "leave").inOrder()
        join.complete(Unit)
        advanceUntilIdle()
        assertThat(result.await().isSuccess).isTrue()
        assertThat(calls).containsExactly("join", "leave", "joined", "destroy").inOrder()
    }

    @Test
    fun `closing during a join that then fails leaves too`() = runTest {
        val calls = mutableListOf<String>()
        val join = CompletableDeferred<Unit>()
        val sut = createRustSpiralRtcSession(aRecordingSession(calls, join))
        val result = async { sut.join(SpiralRtcJoinConfiguration(true, null, null)) }
        advanceUntilIdle()
        sut.close()
        advanceUntilIdle()
        assertThat(calls).containsExactly("join", "leave").inOrder()
        join.completeExceptionally(RustClientException.Generic("members unknown", null))
        assertThat(result.await().exceptionOrNull()).isInstanceOf(ClientException.Generic::class.java)
        advanceUntilIdle()
        assertThat(calls).containsExactly("join", "leave", "destroy").inOrder()
    }

    @Test
    fun `a join asked for before closing, and not begun, never begins`() = runTest {
        val calls = mutableListOf<String>()
        val sut = createRustSpiralRtcSession(aRecordingSession(calls, CompletableDeferred(Unit)))
        val result = async { sut.join(SpiralRtcJoinConfiguration(true, null, null)) }
        sut.close()
        assertThat(result.await().exceptionOrNull()).isInstanceOf(ClientException.Other::class.java)
        advanceUntilIdle()
        assertThat(calls).containsExactly("leave", "destroy").inOrder()
    }

    @Test
    fun `a join that ends in time doesn't leave`() = runTest {
        val calls = mutableListOf<String>()
        val sut = createRustSpiralRtcSession(aRecordingSession(calls, CompletableDeferred(Unit)))
        assertThat(sut.join(SpiralRtcJoinConfiguration(true, null, null)).isSuccess).isTrue()
        advanceUntilIdle()
        assertThat(calls).containsExactly("join", "joined").inOrder()
    }

    @Test
    fun `closing frees a session that could not leave`() = runTest {
        val destroy = lambdaRecorder<Unit> { }
        val sut = createRustSpiralRtcSession(
            FakeFfiMatrixRtcSession(leaveResult = { throw RustClientException.Generic("offline", null) }, destroyResult = destroy)
        )
        sut.close()
        advanceUntilIdle()
        destroy.assertions().isCalledOnce()
    }

    @Test
    fun `an action on a closed session fails`() = runTest {
        val sut = createRustSpiralRtcSession(FakeFfiMatrixRtcSession())
        sut.close()
        assertThat(sut.leave().exceptionOrNull()).isInstanceOf(ClientException.Other::class.java)
    }

    private fun aRecordingSession(calls: MutableList<String>, join: CompletableDeferred<Unit>) = FakeFfiMatrixRtcSession(
        joinResult = {
            calls.add("join")
            join.await()
            calls.add("joined")
        },
        leaveResult = { calls.add("leave") },
        destroyResult = { calls.add("destroy") },
    )

    @Test
    fun `a session whose caller was cancelled is closed`() = runTest {
        val destroy = lambdaRecorder<Unit> { }
        val cancel = lambdaRecorder<Unit> { }
        lateinit var caller: Job
        val room = RustSpiralRoom(
            FakeFfiRoom(
                matrixRtcSessionLambda = {
                    caller.cancel()
                    FakeFfiMatrixRtcSession(cancelResult = cancel, destroyResult = destroy)
                }
            ),
            testCoroutineDispatchers().io,
        )
        caller = launch(start = CoroutineStart.LAZY) { room.createRtcSession() }
        caller.join()
        assertThat(caller.isCancelled).isTrue()
        advanceUntilIdle()
        cancel.assertions().isCalledOnce()
        destroy.assertions().isCalledOnce()
    }

    private fun TestScope.createRustSpiralRtcSession(inner: FakeFfiMatrixRtcSession) = RustSpiralRtcSession(inner, testCoroutineDispatchers().io)
}
