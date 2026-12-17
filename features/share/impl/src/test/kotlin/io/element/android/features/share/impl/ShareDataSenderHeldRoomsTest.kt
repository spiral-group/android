/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.share.impl

import android.net.Uri
import com.google.common.truth.Truth.assertThat
import io.element.android.features.share.api.ShareIntentData
import io.element.android.features.share.api.UriToShare
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomLeaveWork
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.A_MESSAGE
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.FakeRoomLeaveWork
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfigProviderFactory
import io.element.android.libraries.mediaupload.api.MediaSenderRoomFactory
import io.element.android.libraries.mediaupload.test.FakeMediaOptimizationConfigProvider
import io.element.android.libraries.mediaupload.test.FakeMediaSender
import io.element.android.services.appnavstate.impl.DefaultActiveRoomsHolder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * A share borrows a chat's held room by its id and never destroys it; a room the share loaded itself is destroyed on every path.
 */
class ShareDataSenderHeldRoomsTest : RobolectricTest() {
    private val holder = DefaultActiveRoomsHolder()
    private val leaveWork = FakeRoomLeaveWork()

    @Test
    fun `a file shared to chat A while chat B is open on top uses A's held room and loads no other`() = runTest {
        val heldA = joinedRoom(A_ROOM_ID)
        val heldB = joinedRoom(A_ROOM_ID_2)
        holder.addRoom("flow-a", heldA)
        holder.addRoom("flow-b", heldB)
        val loadedA = joinedRoom(A_ROOM_ID)
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, loadedA) }
        val sentTo = mutableListOf<JoinedRoom>()

        val factory = MediaSenderRoomFactory { _, room ->
            sentTo += room
            FakeMediaSender(sendMediaResult = { Result.success(Unit) })
        }
        val result = sender(mediaSenderRoomFactory = factory).send(client, aFileShare(), listOf(A_ROOM_ID))

        assertThat(result.isSuccess).isTrue()
        // Upstream handed the media sender a fresh instance of A (the holder only offered B) and left it alive
        assertThat(sentTo).containsExactly(heldA)
        assertThat(heldA.isDestroyed()).isFalse()
        assertThat(heldB.isDestroyed()).isFalse()
    }

    @Test
    fun `text shared to chat A while chat B is open on top goes through A's held timeline`() = runTest {
        var sentOnHeld = 0
        val heldTimeline = FakeTimeline().apply {
            sendMessageLambda = { _, _, _, _, _ ->
                sentOnHeld++
                Result.success(Unit)
            }
        }
        val heldA = joinedRoom(A_ROOM_ID, heldTimeline)
        holder.addRoom("flow-a", heldA)
        holder.addRoom("flow-b", joinedRoom(A_ROOM_ID_2))
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, joinedRoom(A_ROOM_ID)) }

        val result = sender().send(client, ShareIntentData.PlainText(A_MESSAGE), listOf(A_ROOM_ID))

        assertThat(result.isSuccess).isTrue()
        assertThat(sentOnHeld).isEqualTo(1)
        assertThat(heldA.isDestroyed()).isFalse()
    }

    @Test
    fun `a held room is never destroyed by the share, whether it succeeds, fails or is cancelled`() = runTest {
        val outcomes = listOf<() -> Result<Unit>>(
            { Result.success(Unit) },
            { Result.failure(IllegalStateException("upload failed")) },
            { Result.failure(CancellationException("cancelled")) },
        )
        for (outcome in outcomes) {
            val heldA = joinedRoom(A_ROOM_ID)
            holder.addRoom("flow-a", heldA)
            // The client could load another instance: only the borrowed held one may reach the media sender
            val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, joinedRoom(A_ROOM_ID)) }
            val sentTo = mutableListOf<JoinedRoom>()
            val factory = MediaSenderRoomFactory { _, room ->
                sentTo += room
                FakeMediaSender(sendMediaResult = outcome)
            }
            sendLettingCancellationEnd(sender(mediaSenderRoomFactory = factory), client)
            assertThat(sentTo).containsExactly(heldA)
            assertThat(heldA.isDestroyed()).isFalse()
        }
    }

    @Test
    fun `a room the share loaded is destroyed after a file is sent, fails, or is cancelled`() = runTest {
        val outcomes = listOf<() -> Result<Unit>>(
            { Result.success(Unit) },
            { Result.failure(IllegalStateException("upload failed")) },
            { Result.failure(CancellationException("cancelled")) },
        )
        for (outcome in outcomes) {
            val loaded = joinedRoom(A_ROOM_ID)
            val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, loaded) }
            sendLettingCancellationEnd(sender(mediaSenderRoomFactory = { _, _ -> FakeMediaSender(sendMediaResult = outcome) }), client)
            assertThat(loaded.isDestroyed()).isTrue()
        }
    }

    @Test
    fun `a room the share loaded is destroyed when its media sender cannot be made`() = runTest {
        val loaded = joinedRoom(A_ROOM_ID)
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, loaded) }

        val result = sender(mediaSenderRoomFactory = { _, _ -> error("no media sender") })
            .send(client, aFileShare(), listOf(A_ROOM_ID))

        assertThat(result.isFailure).isTrue()
        assertThat(loaded.isDestroyed()).isTrue()
    }

    @Test
    fun `a room the share loaded to send text is destroyed`() = runTest {
        val loaded = joinedRoom(A_ROOM_ID, FakeTimeline().apply { sendMessageLambda = { _, _, _, _, _ -> Result.success(Unit) } })
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, loaded) }

        val result = sender().send(client, ShareIntentData.PlainText(A_MESSAGE), listOf(A_ROOM_ID))

        assertThat(result.isSuccess).isTrue()
        assertThat(loaded.isDestroyed()).isTrue()
    }

    @Test
    fun `a file shared into a held chat is work on its room until it is sent, so leaving the chat waits for it`() = runTest {
        val heldA = joinedRoom(A_ROOM_ID)
        holder.addRoom("flow-a", heldA)
        val client = FakeMatrixClient()
        var activeWhileSending: Boolean? = null
        val factory = MediaSenderRoomFactory { _, _ ->
            FakeMediaSender(
                sendMediaResult = {
                    activeWhileSending = leaveWork.registered.singleOrNull()?.second?.isActive
                    Result.success(Unit)
                },
            )
        }

        val result = sender(mediaSenderRoomFactory = factory).send(client, aFileShare(), listOf(A_ROOM_ID))

        assertThat(result.isSuccess).isTrue()
        assertThat(leaveWork.registered.map { it.first }).containsExactly(A_ROOM_ID)
        assertThat(activeWhileSending).isTrue()
        // Hardening 6b: the work ends once the SDK's send queue has the media, so the limit bounds its preparation only, which for a long
        // video on a slow phone can outlast ten minutes; a preparation that hangs keeps the left chat's room an hour, not for ever
        assertThat(leaveWork.timeLimits.single()).isEqualTo(1.hours)
        assertThat(leaveWork.registered.single().second.isCompleted).isTrue()
    }

    @Test
    fun `a room the share loaded itself registers no work, it destroys it`() = runTest {
        val loaded = joinedRoom(A_ROOM_ID)
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, loaded) }
        sender(mediaSenderRoomFactory = { _, _ -> FakeMediaSender(sendMediaResult = { Result.success(Unit) }) })
            .send(client, aFileShare(), listOf(A_ROOM_ID))
        assertThat(leaveWork.registered).isEmpty()
        assertThat(loaded.isDestroyed()).isTrue()
    }

    // Hardening 5: the chat's onDestroy (removeRoom, then destroyAfterWork with nothing registered yet, so the room goes at once) runs
    // between the share finding the held room and registering its send on it
    @Test
    fun `a chat left between the share finding its room and registering the send sends through a room of its own, not the destroyed one`() =
        runTest {
            val heldA = joinedRoom(A_ROOM_ID)
            holder.addRoom("flow-a", heldA)
            val loadedA = joinedRoom(A_ROOM_ID)
            val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, loadedA) }
            val leftMeanwhile = object : RoomLeaveWork by leaveWork {
                override fun register(room: JoinedRoom, work: Job, timeLimit: Duration) {
                    if (leaveWork.registered.isEmpty()) {
                        holder.removeRoom("flow-a")
                        room.destroy()
                    }
                    leaveWork.register(room, work, timeLimit)
                }
            }
            val sentTo = mutableListOf<JoinedRoom>()
            val factory = MediaSenderRoomFactory { _, room ->
                sentTo += room
                FakeMediaSender(sendMediaResult = { Result.success(Unit) })
            }

            val result = sender(mediaSenderRoomFactory = factory, roomLeaveWork = leftMeanwhile).send(client, aFileShare(), listOf(A_ROOM_ID))

            assertThat(result.isSuccess).isTrue()
            assertThat(sentTo).containsExactly(loadedA)
            assertThat(loadedA.isDestroyed()).isTrue()
            // The work registered on the left room is let go at once, so nothing waits on a room that is gone
            assertThat(leaveWork.registered.single().second.isCompleted).isTrue()
        }

    @Test
    fun `a chat still open after the send is registered is borrowed, and its leaving waits for the send`() = runTest {
        val heldA = joinedRoom(A_ROOM_ID)
        holder.addRoom("flow-a", heldA)
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, joinedRoom(A_ROOM_ID)) }
        val sentTo = mutableListOf<JoinedRoom>()
        val factory = MediaSenderRoomFactory { _, room ->
            sentTo += room
            FakeMediaSender(sendMediaResult = { Result.success(Unit) })
        }

        sender(mediaSenderRoomFactory = factory).send(client, aFileShare(), listOf(A_ROOM_ID))

        assertThat(sentTo).containsExactly(heldA)
        assertThat(leaveWork.registered).hasSize(1)
    }

    private fun sender(
        mediaSenderRoomFactory: MediaSenderRoomFactory = MediaSenderRoomFactory { _, _ -> FakeMediaSender() },
        roomLeaveWork: RoomLeaveWork = leaveWork,
    ) = DefaultShareDataSender(
        mediaSenderRoomFactory = mediaSenderRoomFactory,
        mediaOptimizationConfigProviderFactory = MediaOptimizationConfigProviderFactory { FakeMediaOptimizationConfigProvider() },
        activeRoomsHolder = holder,
        onSharedData = {},
        roomLeaveWork = roomLeaveWork,
        sharedFileGuard = { SharedFilesCheck(it, withheld = false) }, // AGENT-PLATFORM: every file is outside our private storage here
    )
}

private fun joinedRoom(roomId: RoomId, timeline: Timeline = FakeTimeline()) =
    FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = roomId), liveTimeline = timeline)

private fun FakeJoinedRoom.isDestroyed() = try {
    baseRoom.assertDestroyed()
    true
} catch (_: IllegalStateException) {
    false
}

// A cancelled upload is rethrown by the sender; the test only looks at the rooms afterwards
private suspend fun sendLettingCancellationEnd(sender: DefaultShareDataSender, client: FakeMatrixClient) {
    try {
        sender.send(client, aFileShare(), listOf(A_ROOM_ID))
    } catch (_: CancellationException) {
        // Expected for the cancelled outcome
    }
}

private fun aFileShare() = ShareIntentData.Uris(
    text = A_MESSAGE,
    uris = listOf(UriToShare(uri = Uri.parse("content://image.jpg"), mimeType = MimeTypes.Jpeg)),
)
