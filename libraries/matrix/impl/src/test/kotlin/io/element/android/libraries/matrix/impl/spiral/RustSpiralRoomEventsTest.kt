/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventOrigin
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventWithRelations
import io.element.android.libraries.matrix.api.spiral.events.SpiralObservedEvent
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.events.SpiralRelationType
import io.element.android.libraries.matrix.api.spiral.events.SpiralWriteStart
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralThreadReadException
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoom
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSpiralEventObserver
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiTaskHandle
import io.element.android.libraries.matrix.impl.spiral.events.OBSERVER_CHECK_INTERVAL
import io.element.android.libraries.matrix.impl.spiral.events.RustSpiralRoomEvents
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_DEVICE_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.InteractivePostContent
import org.matrix.rustcomponents.sdk.RawSendException
import org.matrix.rustcomponents.sdk.RelationTypeFilter
import org.matrix.rustcomponents.sdk.SpiralEventListener
import kotlin.time.Duration.Companion.seconds
import org.matrix.rustcomponents.sdk.ClientException as RustClientException
import org.matrix.rustcomponents.sdk.SpiralEventOrigin as RustSpiralEventOrigin
import org.matrix.rustcomponents.sdk.SpiralEventWithRelations as RustSpiralEventWithRelations
import org.matrix.rustcomponents.sdk.SpiralLivePostMarker as RustSpiralLivePostMarker
import org.matrix.rustcomponents.sdk.SpiralObservedEvent as RustSpiralObservedEvent
import org.matrix.rustcomponents.sdk.SpiralPostEditRefusal as RustSpiralPostEditRefusal
import org.matrix.rustcomponents.sdk.SpiralThreadReadException as RustSpiralThreadReadException
import org.matrix.rustcomponents.sdk.SpiralWriteStart as RustSpiralWriteStart

@OptIn(ExperimentalCoroutinesApi::class)
class RustSpiralRoomEventsTest {
    @Test
    fun `a raw send gives the event id`() = runTest {
        val send = lambdaRecorder<String, String, String?, String> { _, _, _ -> AN_EVENT_ID.value }
        val sut = createRustSpiralRoomEvents(FakeFfiRoom(sendRawReturningEventIdLambda = send))
        assertThat(sut.sendRaw("com.spiral.app.action", "{}")).isEqualTo(Result.success(AN_EVENT_ID))
        send.assertions().isCalledOnce().with(value("com.spiral.app.action"), value("{}"), value(null))
    }

    @Test
    fun `a move's send goes under the SDK's transaction id`() = runTest {
        val send = lambdaRecorder<String, String, String?, String> { _, _, _ -> AN_EVENT_ID.value }
        val sut = createRustSpiralRoomEvents(FakeFfiRoom(sendRawReturningEventIdLambda = send))
        assertThat(sut.sendRaw("com.spiral.app.action", "{}", "spiral-write-1")).isEqualTo(Result.success(AN_EVENT_ID))
        send.assertions().isCalledOnce().with(value("com.spiral.app.action"), value("{}"), value("spiral-write-1"))
    }

    @Test
    fun `a write's send carries the host's start to the SDK, and a send without one none`() = runTest {
        val room = FakeFfiRoom(sendRawReturningEventIdLambda = { _, _, _ -> AN_EVENT_ID.value })
        val sut = createRustSpiralRoomEvents(room)
        sut.sendRaw("com.spiral.app.action", "{}", "spiral-write-1", SpiralWriteStart(startedAt = 100.0, nowSeconds = 103.5))
        sut.sendRaw("m.room.message", "{}")
        assertThat(room.sendRawStarts).containsExactly(RustSpiralWriteStart(startedAt = 100.0, nowS = 103.5), null).inOrder()
    }

    @Test
    fun `a resend of a write that may have been sent says so to the SDK, and a first send doesn't`() = runTest {
        val room = FakeFfiRoom(sendRawReturningEventIdLambda = { _, _, _ -> AN_EVENT_ID.value })
        val sut = createRustSpiralRoomEvents(room)
        sut.sendRaw("com.spiral.app.action", "{}", "spiral-write-1")
        sut.sendRaw("com.spiral.app.action", "{}", "spiral-write-1", mayHaveSent = true)
        assertThat(room.sendRawMayHaveSent).containsExactly(false, true).inOrder()
    }

    @Test
    fun `a post's edit content is the SDK's, built for that event from the post carrying the new file`() = runTest {
        val given = mutableListOf<Triple<InteractivePostContent, String, String>>()
        val sut = RustSpiralRoomEvents(
            FakeFfiRoom(spiralPostEditContentLambda = { post, file, eventId ->
                given += Triple(post, file, eventId)
                "the edit"
            }),
            testCoroutineDispatchers().io,
        )
        val post = SpiralPostContent(body = "b", title = "T", appId = "gen-1", runtime = "1.2", aspect = "4:3", stateChannel = "matrix", sha256 = "ab")
        val file = """{"url":"mxc://x/y"}"""

        assertThat(sut.postEditContent(AN_EVENT_ID, post, file)).isEqualTo(Result.success("the edit"))
        assertThat(given.single()).isEqualTo(
            Triple(
                InteractivePostContent(
                    body = "b",
                    appId = "gen-1",
                    runtime = "1.2",
                    title = "T",
                    aspect = "4:3",
                    stateChannel = "matrix",
                    sha256 = "ab",
                    url = null,
                    fileJson = file,
                ),
                file,
                AN_EVENT_ID.value,
            )
        )
    }

    @Test
    fun `each of the SDK's edit refusals is the same refusal, typed, and anything else a client error`() = runTest {
        val refusals = mapOf(
            RustSpiralPostEditRefusal.InvalidEventId() to SpiralPostEditRefusal.InvalidEventId,
            RustSpiralPostEditRefusal.NotAPost() to SpiralPostEditRefusal.NotAPost,
            RustSpiralPostEditRefusal.TooLarge() to SpiralPostEditRefusal.TooLarge,
            RustSpiralPostEditRefusal.NotFound() to SpiralPostEditRefusal.NotFound,
            RustSpiralPostEditRefusal.ReadFailed() to SpiralPostEditRefusal.ReadFailed,
            RustSpiralPostEditRefusal.NotAuthor() to SpiralPostEditRefusal.NotAuthor,
            RustSpiralPostEditRefusal.Redacted() to SpiralPostEditRefusal.Redacted,
            RustSpiralPostEditRefusal.NotEditable() to SpiralPostEditRefusal.NotEditable,
        )
        assertThat(refusals.values.toSet()).containsExactlyElementsIn(SpiralPostEditRefusal.entries)
        val post = SpiralPostContent(body = "b", title = "T", appId = "gen-1", runtime = "1", aspect = "1:1", stateChannel = "matrix", sha256 = "ab")
        refusals.forEach { (thrown, refusal) ->
            val sut = RustSpiralRoomEvents(FakeFfiRoom(spiralPostEditContentLambda = { _, _, _ -> throw thrown }), testCoroutineDispatchers().io)
            val error = sut.postEditContent(AN_EVENT_ID, post, "{}").exceptionOrNull()
            assertThat((error as SpiralPostEditException).refusal).isEqualTo(refusal)
            val checking = RustSpiralRoomEvents(FakeFfiRoom(spiralPostEditCheckLambda = { _, _ -> throw thrown }), testCoroutineDispatchers().io)
            val checkError = checking.postEditCheck(AN_EVENT_ID, post).exceptionOrNull()
            assertThat((checkError as SpiralPostEditException).refusal).isEqualTo(refusal)
        }
        val sut = RustSpiralRoomEvents(
            FakeFfiRoom(spiralPostEditContentLambda = { _, _, _ -> throw RustClientException.Generic("ffi", null) }),
            testCoroutineDispatchers().io,
        )
        assertThat(sut.postEditContent(AN_EVENT_ID, post, "{}").exceptionOrNull()).isInstanceOf(ClientException::class.java)
    }

    @Test
    fun `the check before an upload asks the SDK about that post and that event, with no file`() = runTest {
        val given = mutableListOf<Pair<InteractivePostContent, String>>()
        val sut = RustSpiralRoomEvents(
            FakeFfiRoom(spiralPostEditCheckLambda = { post, eventId -> given += post to eventId }),
            testCoroutineDispatchers().io,
        )
        val post = SpiralPostContent(body = "b", title = "T", appId = "gen-1", runtime = "1", aspect = "1:1", stateChannel = "matrix", sha256 = "ab")

        assertThat(sut.postEditCheck(AN_EVENT_ID, post)).isEqualTo(Result.success(Unit))
        assertThat(given.single().first.appId).isEqualTo("gen-1")
        assertThat(given.single().first.fileJson).isNull()
        assertThat(given.single().second).isEqualTo(AN_EVENT_ID.value)
    }

    @Test
    fun `a lost move is redacted with the SDK's lost-move reason`() = runTest {
        val redact = lambdaRecorder<String, String?, Unit> { _, _ -> }
        val sut = RustSpiralRoomEvents(FakeFfiRoom(redactLambda = redact), testCoroutineDispatchers().io, lostWriteReason = { "the SDK's reason" })
        assertThat(sut.redactLostMove(AN_EVENT_ID).isSuccess).isTrue()
        redact.assertions().isCalledOnce().with(value(AN_EVENT_ID.value), value("the SDK's reason"))
    }

    @Test
    fun `a refused raw send says why`() = runTest {
        suspend fun failure(exception: Exception) = createRustSpiralRoomEvents(
            FakeFfiRoom(sendRawReturningEventIdLambda = { _, _, _ -> throw exception })
        ).sendRaw("t", "{}").exceptionOrNull()

        val insecure = failure(RawSendException.InsecureDevices(mapOf(A_USER_ID.value to listOf(A_DEVICE_ID.value))))
        assertThat((insecure as SpiralRawSendException.InsecureDevices).devices).isEqualTo(mapOf(A_USER_ID to listOf(A_DEVICE_ID)))
        val violations = failure(RawSendException.IdentityViolations(listOf(A_USER_ID.value)))
        assertThat((violations as SpiralRawSendException.IdentityViolations).userIds).containsExactly(A_USER_ID)
        assertThat(failure(RawSendException.CrossVerificationRequired())).isInstanceOf(SpiralRawSendException.CrossVerificationRequired::class.java)
        assertThat(failure(RawSendException.MaybeSent())).isInstanceOf(SpiralRawSendException.MaybeSent::class.java)
        val generic = failure(RawSendException.Generic("offline", "details"))
        assertThat(generic).isInstanceOf(SpiralRawSendException.Other::class.java)
        assertThat(generic).hasMessageThat().isEqualTo("offline")
        assertThat(failure(IllegalStateException("destroyed"))).isInstanceOf(SpiralRawSendException.Other::class.java)
    }

    @Test
    fun `the answers to a refusal are passed on`() = runTest {
        val ignore = lambdaRecorder<Map<String, List<String>>, Unit> { }
        val withdraw = lambdaRecorder<List<String>, Unit> { }
        val sut = createRustSpiralRoomEvents(FakeFfiRoom(ignoreDeviceTrustLambda = ignore, withdrawVerificationLambda = withdraw))
        assertThat(sut.ignoreDeviceTrust(mapOf(A_USER_ID to listOf(A_DEVICE_ID))).isSuccess).isTrue()
        assertThat(sut.withdrawVerification(listOf(A_USER_ID)).isSuccess).isTrue()
        ignore.assertions().isCalledOnce().with(value(mapOf(A_USER_ID.value to listOf(A_DEVICE_ID.value))))
        withdraw.assertions().isCalledOnce().with(value(listOf(A_USER_ID.value)))
    }

    @Test
    fun `an event comes with its relations`() = runTest {
        val load = lambdaRecorder<String, RelationTypeFilter?, RustSpiralEventWithRelations> { _, _ ->
            RustSpiralEventWithRelations(eventJson = "{}", relationsJson = listOf("{1}", "{2}"))
        }
        val sut = createRustSpiralRoomEvents(FakeFfiRoom(spiralLoadOrFetchEventWithRelationsLambda = load))
        val expected = Result.success(SpiralEventWithRelations("{}", listOf("{1}", "{2}")))
        assertThat(sut.loadOrFetchEventWithRelations(AN_EVENT_ID)).isEqualTo(expected)
        SpiralRelationType.entries.forEach { sut.loadOrFetchEventWithRelations(AN_EVENT_ID, it) }
        load.assertions().isCalledExactly(5).withSequence(
            listOf(value(AN_EVENT_ID.value), value(null)),
            listOf(value(AN_EVENT_ID.value), value(RelationTypeFilter.REFERENCE)),
            listOf(value(AN_EVENT_ID.value), value(RelationTypeFilter.ANNOTATION)),
            listOf(value(AN_EVENT_ID.value), value(RelationTypeFilter.REPLACEMENT)),
            listOf(value(AN_EVENT_ID.value), value(RelationTypeFilter.THREAD)),
        )
    }

    @Test
    fun `a thread's live post is the SDK's read, for the thread and the draft, and none when it has none`() = runTest {
        val read = lambdaRecorder<String, String, RustSpiralLivePostMarker?> { root, _ ->
            if (root == "\$root") RustSpiralLivePostMarker(roomId = "!r:x", eventId = "\$post", roomName = "Room") else null
        }
        val sut = createRustSpiralRoomEvents(FakeFfiRoom(spiralPostLivePostLambda = read))
        assertThat(sut.livePost(EventId("\$root"), EventId("\$draft"))).isEqualTo(Result.success(SpiralLivePostMarker("!r:x", "\$post", "Room")))
        assertThat(sut.livePost(EventId("\$other"), EventId("\$draft"))).isEqualTo(Result.success(null))
        read.assertions().isCalledExactly(2).withSequence(
            listOf(value("\$root"), value("\$draft")),
            listOf(value("\$other"), value("\$draft")),
        )
    }

    @Test
    fun `every kind of failed thread read is the app's own kind, never none`() = runTest {
        val kinds = mapOf(
            RustSpiralThreadReadException.Unavailable("403: the server's words") to SpiralThreadReadException.Unavailable::class.java,
            RustSpiralThreadReadException.Undecryptable() to SpiralThreadReadException.Undecryptable::class.java,
            RustSpiralThreadReadException.Incomplete() to SpiralThreadReadException.Incomplete::class.java,
            RustSpiralThreadReadException.TooLong() to SpiralThreadReadException.TooLong::class.java,
        )
        kinds.forEach { (thrown, wanted) ->
            val sut = createRustSpiralRoomEvents(FakeFfiRoom(spiralPostLivePostLambda = { _, _ -> throw thrown }))
            val failure = sut.livePost(EventId("\$root"), EventId("\$draft")).exceptionOrNull()
            assertThat(failure).isInstanceOf(wanted)
            // The server's words may name the room: they never reach the app's message
            assertThat(failure!!.message).doesNotContain("403")
        }
    }

    @Test
    fun `observed events are mapped, and the subscription ends with the collection`() = runTest {
        var listener: SpiralEventListener? = null
        val cancel = lambdaRecorder<Unit> { }
        val destroy = lambdaRecorder<Unit> { }
        val observer = FakeFfiSpiralEventObserver(
            subscribeResult = { eventTypes, newListener ->
                assertThat(eventTypes).containsExactly("com.spiral.app.action")
                listener = newListener
                // The snapshot comes before subscribe returns
                newListener.onEvents(listOf(anObservedEvent(origin = RustSpiralEventOrigin.CACHE, timestamp = null, isUtd = true)))
                FakeFfiTaskHandle(cancelResult = cancel)
            },
            destroyResult = destroy,
        )
        val sut = createRustSpiralRoomEvents(FakeFfiRoom(spiralEventObserverLambda = { observer }))
        sut.observe(setOf("com.spiral.app.action")).test {
            assertThat(awaitItem()).containsExactly(
                SpiralObservedEvent(AN_EVENT_ID, "com.spiral.app.action", "{}", null, SpiralEventOrigin.CACHE, isUnableToDecrypt = true)
            )
            listener!!.onEvents(listOf(anObservedEvent(RustSpiralEventOrigin.SYNC, 12u), anObservedEvent(RustSpiralEventOrigin.PAGINATION, 1u)))
            val events = awaitItem()
            assertThat(events.map { it.origin }).containsExactly(SpiralEventOrigin.SYNC, SpiralEventOrigin.PAGINATION).inOrder()
            assertThat(events.map { it.timestamp }).containsExactly(12L, 1L).inOrder()
            cancel.assertions().isNeverCalled()
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        cancel.assertions().isCalledOnce()
        destroy.assertions().isCalledOnce()
    }

    @Test
    fun `a slow collector loses no batch`() = runTest {
        var listener: SpiralEventListener? = null
        val observer = FakeFfiSpiralEventObserver(
            subscribeResult = { _, newListener ->
                listener = newListener
                FakeFfiTaskHandle()
            }
        )
        val sut = createRustSpiralRoomEvents(FakeFfiRoom(spiralEventObserverLambda = { observer }))
        sut.observe(setOf("t")).test {
            advanceTimeBy(1.seconds)
            repeat(500) { listener!!.onEvents(listOf(anObservedEvent(timestamp = it.toULong()))) }
            runCurrent()
            repeat(500) { assertThat(awaitItem().single().timestamp).isEqualTo(it.toLong()) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an observer that could not start fails the flow`() = runTest {
        val sut = createRustSpiralRoomEvents(
            FakeFfiRoom(spiralEventObserverLambda = { throw RustClientException.Generic("The event cache is disabled", null) })
        )
        sut.observe(setOf("t")).test {
            assertThat(awaitError()).isInstanceOf(ClientException.Generic::class.java)
        }
    }

    @Test
    fun `a subscription that failed fails the flow and frees the observer`() = runTest {
        val destroy = lambdaRecorder<Unit> { }
        val observer = FakeFfiSpiralEventObserver(
            subscribeResult = { _, _ -> throw RustClientException.Generic("broken", null) },
            destroyResult = destroy,
        )
        val sut = createRustSpiralRoomEvents(FakeFfiRoom(spiralEventObserverLambda = { observer }))
        sut.observe(setOf("t")).test {
            assertThat(awaitError()).isInstanceOf(ClientException.Generic::class.java)
        }
        destroy.assertions().isCalledOnce()
    }

    @Test
    fun `an observer that stopped fails the flow after its last events`() = runTest {
        var isFinished = false
        var listener: SpiralEventListener? = null
        val destroy = lambdaRecorder<Unit> { }
        val observer = FakeFfiSpiralEventObserver(
            subscribeResult = { _, newListener ->
                listener = newListener
                FakeFfiTaskHandle(isFinishedResult = { isFinished })
            },
            destroyResult = destroy,
        )
        val sut = createRustSpiralRoomEvents(FakeFfiRoom(spiralEventObserverLambda = { observer }))
        sut.observe(setOf("t")).test {
            advanceTimeBy(OBSERVER_CHECK_INTERVAL * 10)
            expectNoEvents()
            listener!!.onEvents(listOf(anObservedEvent(timestamp = 1u)))
            isFinished = true
            assertThat(awaitItem().single().timestamp).isEqualTo(1L)
            assertThat(awaitError()).isInstanceOf(ClientException.Other::class.java)
        }
        destroy.assertions().isCalledOnce()
    }

    private fun anObservedEvent(
        origin: RustSpiralEventOrigin = RustSpiralEventOrigin.SYNC,
        timestamp: ULong? = 0u,
        isUtd: Boolean = false,
    ) = RustSpiralObservedEvent(
        eventId = AN_EVENT_ID.value,
        eventType = "com.spiral.app.action",
        eventJson = "{}",
        timestamp = timestamp,
        origin = origin,
        isUtd = isUtd,
    )

    private fun TestScope.createRustSpiralRoomEvents(room: FakeFfiRoom) = RustSpiralRoomEvents(room, testCoroutineDispatchers().io)
}
