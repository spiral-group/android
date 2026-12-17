/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.share

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.model.FeedShareMessage
import io.element.android.libraries.feed.test.A_POST_ID
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import io.element.android.libraries.roomselect.api.RoomSelectMode
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.appnavstate.test.FakeActiveRoomsHolder
import io.element.android.tests.testutils.lambda.lambdaError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** W12 § 6.10: the message the server built goes as plain text, one chat after the other, each once. */
class FeedPostSharerTest {
    private val roomA = RoomId("!a:spiral.md")
    private val roomB = RoomId("!b:spiral.md")
    private val roomC = RoomId("!c:spiral.md")

    private data class Sent(val roomId: RoomId, val body: String, val htmlBody: String?, val asPlainText: Boolean)

    private val sent = mutableListOf<Sent>()

    private fun aClient(roomIds: List<RoomId>) = FakeMatrixClient().apply {
        roomIds.forEach { roomId ->
            val timeline = FakeTimeline().apply {
                sendMessageLambda = { body, htmlBody, _, _, asPlainText ->
                    sent += Sent(roomId, body, htmlBody, asPlainText)
                    Result.success(Unit)
                }
            }
            givenGetRoomResult(roomId, FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = roomId), liveTimeline = timeline))
        }
    }

    @Test
    fun `the server's message is sent as plain text, its stars kept, no formatted body`() = runTest {
        val body = "Spring *really* is here\n\nhttps://spiral.md/feed/$A_POST_ID"
        val service = FakeFeedService(shareResult = { _, _, _ -> FeedResult.Success(FeedShareMessage(body = body, shares = 1)) })
        val result = FeedPostSharer(service, aClient(listOf(roomA)), FakeActiveRoomsHolder()).share(A_POST_ID, listOf(roomA)) { true }
        assertThat(sent).containsExactly(Sent(roomA, body, htmlBody = null, asPlainText = true))
        assertThat(result).isEqualTo(FeedShareResult(sent = 1, failed = 0, reasons = emptyList()))
    }

    @Test
    fun `each chat in turn, a refused one says why once, and the others still go`() = runTest {
        val shared = mutableListOf<String>()
        val service = FakeFeedService(shareResult = { _, roomId, _ ->
            shared += roomId
            when (roomId) {
                roomB.value -> FeedResult.Failure(FeedError.ShareBridgedRoom)
                else -> FeedResult.Success(FeedShareMessage(body = "hi", shares = 1))
            }
        })
        val result = FeedPostSharer(service, aClient(listOf(roomA, roomC)), FakeActiveRoomsHolder()).share(A_POST_ID, listOf(roomA, roomB, roomC)) { true }
        assertThat(shared).containsExactly(roomA.value, roomB.value, roomC.value).inOrder()
        assertThat(sent.map { it.roomId }).containsExactly(roomA, roomC).inOrder()
        assertThat(result).isEqualTo(FeedShareResult(sent = 2, failed = 1, reasons = listOf(SpiralStrings.screen_feed_share_bridged_room)))
    }

    @Test
    fun `leaving the page stops before the next chat, the one on its way finishes`() = runTest {
        var isWanted = true
        val service = FakeFeedService(shareResult = { _, _, _ ->
            // The person leaves while the first chat's share is on its way
            isWanted = false
            FeedResult.Success(FeedShareMessage(body = "hi", shares = 1))
        })
        val result = FeedPostSharer(service, aClient(listOf(roomA, roomB)), FakeActiveRoomsHolder()).share(A_POST_ID, listOf(roomA, roomB)) { isWanted }
        assertThat(sent.map { it.roomId }).containsExactly(roomA)
        assertThat(result.sent).isEqualTo(1)
    }

    @Test
    fun `a share is started once, whatever the picker confirms again`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedShareMessage>>()
        var calls = 0
        val service = FakeFeedService(shareResult = { _, _, _ ->
            calls++
            answer.await()
        })
        var done = 0
        // The session's scope, a child of the test's, so that the scheduler runs it
        val session = CoroutineScope(coroutineContext + SupervisorJob())
        val shares = FeedShares(A_POST_ID, FeedPostSharer(service, aClient(listOf(roomA)), FakeActiveRoomsHolder()), SnackbarDispatcher(), session) { done++ }
        shares.start(listOf(roomA))
        shares.start(listOf(roomA))
        testScheduler.advanceUntilIdle()
        assertThat(shares.isSharing.value).isTrue()
        answer.complete(FeedResult.Success(FeedShareMessage(body = "hi", shares = 1)))
        testScheduler.advanceUntilIdle()
        shares.start(listOf(roomA))
        testScheduler.advanceUntilIdle()
        assertThat(calls).isEqualTo(1)
        assertThat(sent).hasSize(1)
        assertThat(done).isEqualTo(1)
        assertThat(shares.isSharing.value).isFalse()
        session.cancel()
    }

    @Test
    fun `a share left before the first chat says nothing, and a stopped share closes nothing`() = runTest {
        val session = CoroutineScope(coroutineContext + SupervisorJob())
        val snackbars = SnackbarDispatcher()
        var done = 0
        val service = FakeFeedService(shareResult = { _, _, _ -> lambdaError() })
        // The page goes before the first chat's turn
        val shares = FeedShares(A_POST_ID, FeedPostSharer(service, aClient(listOf(roomA)), FakeActiveRoomsHolder()), snackbars, session) { done++ }
        shares.stop()
        shares.start(listOf(roomA))
        testScheduler.advanceUntilIdle()
        assertThat(snackbars.snackbarMessage.first()).isNull()
        assertThat(done).isEqualTo(0)
        assertThat(sent).isEmpty()
        session.cancel()
    }

    @Test
    fun `the picker offers Spiral chats only, five at most, in the share's words`() {
        val params = feedShareParams(A_SESSION_ID)
        val mode = params.mode as RoomSelectMode.Spiral
        assertThat(mode.filter).isEqualTo(RoomSelectFilter.FeedShare)
        assertThat(mode.titleRes).isEqualTo(SpiralStrings.screen_feed_share_title)
        assertThat(mode.confirmRes).isEqualTo(SpiralStrings.screen_feed_share_action)
        assertThat(params.maxNumberOfRooms).isEqualTo(5)
        assertThat(params.sessionId).isEqualTo(A_SESSION_ID)
    }
}
