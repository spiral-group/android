/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralAppPublishException
import io.element.android.features.spiralpost.api.SpiralAppPublisher
import io.element.android.features.spiralpost.api.SpiralDraftOutcome
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.api.SpiralPostRawSend
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralUpdateRefusal
import io.element.android.features.spiralpost.test.aSpiralDraft
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.matrix.api.spiral.posts.SpiralThreadReadException
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.matrix.test.spiral.posts.PublishDestinationCall
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.services.toolbox.test.strings.FakeStringProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultSpiralDraftPublishingTest {
    private val dmId = RoomId("!dm:server.org")
    private val groupId = RoomId("!group:server.org")
    private val otherId = RoomId("!other:server.org")
    private val draft = aSpiralDraft()
    private val post = SpiralPostContent(body = "Poll", title = "Poll", appId = "gen-1", runtime = "1", aspect = "1:1", stateChannel = "matrix", sha256 = "aa")
    private val sendable = SpiralDraftVerdict.Sendable(
        SpiralPackedPost(byteArrayOf(1), post),
        SpiralAppArtifact("aa", aSpiralAppManifest(), byteArrayOf(1), isCompiled = false),
    )

    // What went into the thread, and what the publisher was asked
    private val threadSends = mutableListOf<String>()
    private val published = mutableListOf<RoomId>()
    private val updated = mutableListOf<Pair<RoomId, EventId>>()
    private val markerContents = mutableListOf<Pair<SpiralLivePostMarker, SpiralLivePostAction>>()
    private val destinationCalls = mutableListOf<PublishDestinationCall>()

    private val reads = mutableListOf<Pair<EventId, EventId>>()

    private fun TestScope.thread(read: () -> Result<SpiralLivePostMarker?> = { Result.success(null) }) =
        FakeBaseRoom(
            roomId = dmId,
            roomCoroutineScope = backgroundScope,
            spiral = FakeSpiralRoom(
                events = FakeSpiralRoomEvents(
                    livePostResult = { root, draftId ->
                        reads += root to draftId
                        read()
                    },
                    sendRawResult = { _, content, _ ->
                        threadSends += content
                        Result.success(EventId("\$marker"))
                    },
                ),
            ),
        )

    private fun TestScope.joined(roomId: RoomId, name: String, sendRaw: (String) -> Result<EventId> = { Result.success(EventId("\$post")) }) =
        FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomId = roomId,
                initialRoomInfo = aRoomInfo(id = roomId, name = name),
                roomCoroutineScope = backgroundScope,
                spiral = FakeSpiralRoom(events = FakeSpiralRoomEvents(sendRawResult = { _, content, _ -> sendRaw(content) })),
            ),
        )

    private val artifacts = FakeSpiralPostArtifacts(
        publishDestinationResult = { call ->
            destinationCalls += call
            SpiralPublishDestination(update = call.livePost, publishRoomId = call.draftTargetRoomId ?: call.hereRoomId)
        },
        livePostMarkerContentResult = { marker, action, _, _ ->
            markerContents += marker to action
            "marker-$action"
        },
    )

    private val publisher = object : SpiralAppPublisher {
        var publishResult: suspend (SpiralPostRawSend?) -> Result<EventId> = { Result.success(EventId("\$post")) }
        var updateResult: suspend (SpiralPostRawSend?) -> Result<EventId> = { Result.success(EventId("\$edit")) }

        override suspend fun publish(packed: ByteArray, post: SpiralPostContent, room: BaseRoom, send: SpiralPostRawSend?): Result<EventId> {
            published += room.roomId
            return publishResult(send)
        }

        override suspend fun publishTemplate(manifestJson: String, module: String, title: String, room: BaseRoom, send: SpiralPostRawSend?) =
            error("not a draft's")

        override suspend fun update(packed: ByteArray, post: SpiralPostContent, room: BaseRoom, eventId: EventId, send: SpiralPostRawSend?): Result<EventId> {
            updated += room.roomId to eventId
            return updateResult(send)
        }
    }

    private fun publishing(client: FakeMatrixClient = FakeMatrixClient()) =
        DefaultSpiralDraftPublishing(client, artifacts, publisher, FakeStringProvider())

    @Test
    fun `the live post is the room's read of the draft's thread, from the server, as Rust orders it`() = runTest {
        val live = SpiralLivePostMarker(groupId.value, "\$post", "Group")

        val read = publishing().livePost(draft, thread { Result.success(live) })

        assertThat(read).isEqualTo(Result.success(live))
        assertThat(reads).containsExactly(draft.threadRoot to draft.eventId)
        assertThat(destinationCalls).isEmpty()
    }

    @Test
    fun `a thread with no marker reads as none, and a failed read stays a failure of its kind`() = runTest {
        assertThat(publishing().livePost(draft, thread { Result.success(null) })).isEqualTo(Result.success(null))

        val failure = publishing().livePost(draft, thread { Result.failure(SpiralThreadReadException.Unavailable()) }).exceptionOrNull()

        assertThat(failure).isInstanceOf(SpiralThreadReadException.Unavailable::class.java)
    }

    @Test
    fun `a read cut short is thrown on, never a failed read`() = runTest {
        val cut = try {
            publishing().livePost(draft, thread { Result.failure(CancellationException("left")) })
            null
        } catch (e: CancellationException) {
            e
        }

        assertThat(cut).hasMessageThat().isEqualTo("left")
    }

    @Test
    fun `the destination is the crate's answer over the live post read`() = runTest {
        val live = SpiralLivePostMarker(groupId.value, "\$post", "Group")

        val destination = publishing().destination(draft, thread(), livePost = live, publishRoomId = null).getOrThrow()

        assertThat(destinationCalls.single()).isEqualTo(
            PublishDestinationCall(
                hereRoomId = dmId.value,
                livePost = live,
                publishRoomId = null,
                draftTargetRoomId = draft.targetRoomId,
                draftSender = draft.sender.value,
                ownUserId = A_SESSION_ID.value,
            )
        )
        assertThat(destination.update).isEqualTo(live)
        assertThat(reads).isEmpty()
    }

    @Test
    fun `a new post whose send fails is a failure, and no marker says it went`() = runTest {
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, joined(groupId, "Group")) }
        publisher.publishResult = { Result.failure(SpiralAppPublishException.Send(IllegalStateException("offline"))) }

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(null, groupId.value), asNew = false, sheet = null)

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.Failed)
        assertThat(markerContents).isEmpty()
        assertThat(threadSends).isEmpty()
    }

    @Test
    fun `an update that fails is a failure, never updated, and no marker says it was`() = runTest {
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, joined(groupId, "Group")) }
        publisher.updateResult = { Result.failure(SpiralAppPublishException.Send(IllegalStateException("offline"))) }
        val live = SpiralLivePostMarker(groupId.value, "\$live", "Group")

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(live, otherId.value), asNew = false, sheet = null)

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.Failed)
        assertThat(updated).containsExactly(groupId to EventId("\$live"))
        assertThat(markerContents).isEmpty()
        assertThat(threadSends).isEmpty()
    }

    @Test
    fun `send publishes into the destination's room and writes the published marker into the thread`() = runTest {
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, joined(groupId, "Group")) }

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(null, groupId.value), asNew = false, sheet = null)

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.Published(groupId, "Group", EventId("\$post"), SpiralLivePostMarker(groupId.value, "\$post", "Group")))
        assertThat(published).containsExactly(groupId)
        assertThat(markerContents.single()).isEqualTo(SpiralLivePostMarker(groupId.value, "\$post", "Group") to SpiralLivePostAction.Published)
        assertThat(threadSends).containsExactly("marker-Published")
    }

    @Test
    fun `a destination the person isn't in fails, uploads nothing, and is never here`() = runTest {
        val client = FakeMatrixClient().apply { givenGetRoomResult(dmId, joined(dmId, "DM")) }

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(null, groupId.value), asNew = false, sheet = null)

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.Failed)
        assertThat(published).isEmpty()
        assertThat(threadSends).isEmpty()
    }

    @Test
    fun `update edits the live post in the marker's room, never the publish room, and writes the updated marker`() = runTest {
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, joined(groupId, "Group")) }
        val live = SpiralLivePostMarker(groupId.value, "\$live", "Old name")

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(live, otherId.value), asNew = false, sheet = null)

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.Updated(groupId, "Group", live.copy(roomName = "Group")))
        assertThat(updated).containsExactly(groupId to EventId("\$live"))
        assertThat(published).isEmpty()
        assertThat(markerContents.single()).isEqualTo(live.copy(roomName = "Group") to SpiralLivePostAction.Updated)
    }

    @Test
    fun `publish as new goes to the publish room even with a live post`() = runTest {
        val client = FakeMatrixClient().apply { givenGetRoomResult(otherId, joined(otherId, "Other")) }
        val live = SpiralLivePostMarker(groupId.value, "\$live", "Group")

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(live, otherId.value), asNew = true, sheet = null)

        assertThat((outcome as SpiralDraftOutcome.Published).roomId).isEqualTo(otherId)
        assertThat(updated).isEmpty()
        assertThat(published).containsExactly(otherId)
    }

    @Test
    fun `too large is said as such, and no marker is written`() = runTest {
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, joined(groupId, "Group")) }
        publisher.publishResult = { Result.failure(SpiralAppPublishException.TooLarge(3_000_000)) }

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(null, groupId.value), asNew = false, sheet = null)

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.TooLarge)
        assertThat(threadSends).isEmpty()
    }

    @Test
    fun `content the SDK builds none of is too large to publish, not a failure, and no marker is written`() = runTest {
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, joined(groupId, "Group")) }
        publisher.publishResult = { Result.failure(SpiralAppPublishException.ContentTooLarge()) }

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(null, groupId.value), asNew = false, sheet = null)

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.PublishTooLarge)
        assertThat(threadSends).isEmpty()
    }

    @Test
    fun `not now on the resolve sheet sends nothing and says nothing`() = runTest {
        val refusal = SpiralRawSendException.IdentityViolations(listOf(UserId("@bob:server.org")))
        val sends = mutableListOf<String>()
        val group = joined(groupId, "Group") {
            sends += it
            Result.failure(refusal)
        }
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, group) }
        // The publisher's own way: the caller's send, then a Send failure carrying what it said
        publisher.publishResult = { send ->
            send!!.send("content").fold({ Result.success(it) }, { Result.failure(SpiralAppPublishException.Send(it)) })
        }
        val asked = mutableListOf<SpiralRawSendException>()

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(null, groupId.value), asNew = false) { refusal, _ ->
            asked += refusal
            SpiralRefusalAnswer.NotNow
        }

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.NotNow)
        // Asked about Bob, the one user the refusal names
        assertThat(asked.map { (it as SpiralRawSendException.IdentityViolations).userIds }).containsExactly(refusal.userIds)
        assertThat(sends).hasSize(1)
        assertThat(threadSends).isEmpty()
    }

    @Test
    fun `a resolve sheet that couldn't be shown fails the publish, for the person to be told, and writes no marker`() = runTest {
        val refusal = SpiralRawSendException.IdentityViolations(listOf(UserId("@bob:server.org")))
        val group = joined(groupId, "Group") { Result.failure(refusal) }
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, group) }
        publisher.publishResult = { send ->
            send!!.send("content").fold({ Result.success(it) }, { Result.failure(SpiralAppPublishException.Send(it)) })
        }

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(null, groupId.value), asNew = false) { _, _ ->
            SpiralRefusalAnswer.NotShown
        }

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.Failed)
        assertThat(threadSends).isEmpty()
    }

    @Test
    fun `send anyway resolves the identity and sends again`() = runTest {
        val refusal = SpiralRawSendException.IdentityViolations(listOf(UserId("@bob:server.org")))
        var tries = 0
        val withdrawn = mutableListOf<List<UserId>>()
        val group = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomId = groupId,
                initialRoomInfo = aRoomInfo(id = groupId, name = "Group"),
                roomCoroutineScope = backgroundScope,
                spiral = FakeSpiralRoom(
                    events = FakeSpiralRoomEvents(
                        sendRawResult = { _, _, _ -> if (tries++ == 0) Result.failure(refusal) else Result.success(EventId("\$post")) },
                        withdrawVerificationResult = {
                            withdrawn += it
                            Result.success(Unit)
                        },
                    ),
                ),
            ),
        )
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, group) }
        publisher.publishResult = { send -> send!!.send("content") }

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(null, groupId.value), asNew = false) { _, _ ->
            SpiralRefusalAnswer.SendAnyway
        }

        assertThat((outcome as SpiralDraftOutcome.Published).roomId).isEqualTo(groupId)
        assertThat(withdrawn).containsExactly(listOf(UserId("@bob:server.org")))
        assertThat(tries).isEqualTo(2)
    }

    // The publisher's own way for an update: the SDK's edit content, then the caller's send, a Send failure carrying what it said
    private val sendsTheEdit: suspend (SpiralPostRawSend?) -> Result<EventId> = { send ->
        send!!.send("edit").fold({ Result.success(it) }, { Result.failure(SpiralAppPublishException.Send(it)) })
    }

    @Test
    fun `an update is said and marked only once its send returns`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val group = joined(groupId, "Group") {
            Result.success(EventId("\$edit"))
        }
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, group) }
        val live = SpiralLivePostMarker(groupId.value, "\$live", "Group")
        publisher.updateResult = { send ->
            gate.await()
            sendsTheEdit(send)
        }

        val outcome = async {
            publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(live, otherId.value), asNew = false, sheet = null)
        }
        runCurrent()

        assertThat(outcome.isCompleted).isFalse()
        assertThat(markerContents).isEmpty()
        assertThat(threadSends).isEmpty()

        gate.complete(Unit)

        assertThat(outcome.await()).isEqualTo(SpiralDraftOutcome.Updated(groupId, "Group", live))
        assertThat(threadSends).containsExactly("marker-Updated")
    }

    @Test
    fun `an update's send refused for an identity asks on the resolve sheet, and not now says nothing and marks nothing`() = runTest {
        val refusal = SpiralRawSendException.IdentityViolations(listOf(UserId("@bob:server.org")))
        val sends = mutableListOf<String>()
        val group = joined(groupId, "Group") {
            sends += it
            Result.failure(refusal)
        }
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, group) }
        publisher.updateResult = sendsTheEdit
        val asked = mutableListOf<SpiralRawSendException>()
        val live = SpiralLivePostMarker(groupId.value, "\$live", "Group")

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(live, otherId.value), asNew = false) { refused, _ ->
            asked += refused
            SpiralRefusalAnswer.NotNow
        }

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.NotNow)
        // Asked about Bob, the one user the refusal names
        assertThat(asked.map { (it as SpiralRawSendException.IdentityViolations).userIds }).containsExactly(refusal.userIds)
        assertThat(sends).containsExactly("edit")
        assertThat(markerContents).isEmpty()
        assertThat(threadSends).isEmpty()
    }

    @Test
    fun `send anyway on an update's refusal sends the edit again, then says updated`() = runTest {
        val refusal = SpiralRawSendException.IdentityViolations(listOf(UserId("@bob:server.org")))
        var tries = 0
        val group = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomId = groupId,
                initialRoomInfo = aRoomInfo(id = groupId, name = "Group"),
                roomCoroutineScope = backgroundScope,
                spiral = FakeSpiralRoom(
                    events = FakeSpiralRoomEvents(
                        sendRawResult = { _, _, _ -> if (tries++ == 0) Result.failure(refusal) else Result.success(EventId("\$edit")) },
                        withdrawVerificationResult = { Result.success(Unit) },
                    ),
                ),
            ),
        )
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, group) }
        publisher.updateResult = sendsTheEdit
        val live = SpiralLivePostMarker(groupId.value, "\$live", "Group")

        val outcome = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(live, otherId.value), asNew = false) { _, _ ->
            SpiralRefusalAnswer.SendAnyway
        }

        assertThat(outcome).isEqualTo(SpiralDraftOutcome.Updated(groupId, "Group", live))
        assertThat(tries).isEqualTo(2)
        assertThat(threadSends).containsExactly("marker-Updated")
    }

    @Test
    fun `each of the SDK's edit refusals is told as the person should hear it, and nothing is marked`() = runTest {
        val client = FakeMatrixClient().apply { givenGetRoomResult(groupId, joined(groupId, "Group")) }
        val live = SpiralLivePostMarker(groupId.value, "\$live", "Group")
        val expected = mapOf(
            // A deleted post, or one the server doesn't have, is gone
            SpiralPostEditRefusal.Redacted to SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.Gone),
            SpiralPostEditRefusal.NotFound to SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.Gone),
            // A read that failed is never «gone»: try again
            SpiralPostEditRefusal.ReadFailed to SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.TryAgain),
            SpiralPostEditRefusal.NotAuthor to SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.NotUpdatable),
            SpiralPostEditRefusal.NotAPost to SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.NotUpdatable),
            SpiralPostEditRefusal.NotEditable to SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.NotUpdatable),
            SpiralPostEditRefusal.TooLarge to SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.TooLarge),
            SpiralPostEditRefusal.InvalidEventId to SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.NotUpdatable),
        )
        assertThat(expected.keys).containsExactlyElementsIn(SpiralPostEditRefusal.entries)

        expected.forEach { (refusal, outcome) ->
            publisher.updateResult = { Result.failure(SpiralAppPublishException.EditRefused(refusal)) }

            val said = publishing(client).publish(draft, sendable, thread(), SpiralPublishDestination(live, otherId.value), asNew = false, sheet = null)

            assertThat(said).isEqualTo(outcome)
        }
        assertThat(markerContents).isEmpty()
        assertThat(threadSends).isEmpty()
    }
}
