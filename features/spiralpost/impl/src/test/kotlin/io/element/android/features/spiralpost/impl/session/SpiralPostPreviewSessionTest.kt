/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostActivation
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostShared
import io.element.android.features.spiralpost.test.FakeSpiralPostInstance
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.ProgressCallback
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MatrixMediaLoader
import io.element.android.libraries.matrix.api.media.MediaFile
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPreparedWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteSummary
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPostReader
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPosts
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostBridge
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostTouches
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppPostSnapshot
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith

/** A draft's preview session (I6 § 2.9; iOS `SpiralAppPreviewSessionTests`): writes fold on the phone, nothing is sent, nothing outlives it. */
@RunWith(AndroidJUnit4::class)
class SpiralPostPreviewSessionTest {
    private val me = SessionId("@me:server.org")
    private val group = RoomId("!group:server.org")

    private inner class Harness(private val scope: TestScope) {
        val readersMade = mutableListOf<EventId>()
        val built = mutableListOf<Pair<EventId, Long>>()

        /** The summary and whom it mentions each action was built with. */
        val builtWith = mutableListOf<Pair<String?, List<String>>>()
        var refusal: SpiralWriteRefusal? = null

        /** What the crate's write summary refuses with, if anything. */
        var summaryRefusal: SpiralWriteRefusal? = null
        var landing: Result<RoomId> = Result.success(group)
        var landingAsks = 0

        /** The writes the fold was handed with each new one, oldest first. */
        val handed = mutableListOf<List<SpiralPendingWrite>>()

        val reader = FakeSpiralAppPostReader(
            snapshotResult = { Result.success(aSpiralAppPostSnapshot(stateJson = "{}", highestSeq = 0, knownCount = 0)) },
            prepareWriteResult = { op, pending ->
                handed += pending
                refusal?.let { Result.failure(SpiralWriteRefusedException(it)) }
                    ?: Result.success(SpiralPreparedWrite("""{"votes":${pending.size + 1},"last":$op}""", pending.size + 1L, "t${pending.size + 1}"))
            },
            // A summary the crate rewrites, saying whom it pings and which move it answers
            writeSummaryResult = { summary, _, _, _ ->
                summaryRefusal?.let { Result.failure(SpiralWriteRefusedException(it)) } ?: Result.success(
                    summary?.let { SpiralWriteSummary("""{"line":"rewritten"}""", listOf("@bob:server.org"), listOf("\$bobMoved")) }
                        ?: SpiralWriteSummary(null, emptyList(), emptyList())
                )
            },
        )

        private val posts = FakeSpiralAppPosts(
            newPostReaderResult = { id, _ ->
                readersMade += id
                reader
            },
            buildActionResult = { id, _, seq, summary, mentions ->
                built += id to seq
                builtWith += summary to mentions
                Result.success("action $seq")
            },
        )

        // A room nobody may send in: the preview never does
        val landed = FakeBaseRoom(roomId = group, sessionId = me, roomCoroutineScope = scope.backgroundScope).apply {
            givenRoomMembersState(
                RoomMembersState.Ready(
                    persistentListOf(
                        aRoomMember(UserId("@me:server.org")),
                        aRoomMember(UserId("@bob:server.org")),
                        aRoomMember(UserId("@agent-helper:server.org")),
                    )
                )
            )
        }
        val client = FakeMatrixClient(sessionId = me).apply { givenGetRoomResult(group, landed) }

        /** A landing room [id] whose roster in hand is the person alone, whose load does [load], as the real room's does; its closes counted. */
        fun lonely(
            id: RoomId = group,
            membership: CurrentUserMembership = CurrentUserMembership.JOINED,
            load: FakeBaseRoom.() -> Unit = {},
        ): CountedRoom {
            val info = aRoomInfo(id = id, currentUserMembership = membership)
            val fake = FakeBaseRoom(roomId = id, sessionId = me, roomCoroutineScope = scope.backgroundScope, initialRoomInfo = info)
            fake.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me.value)))))
            fake.givenUpdateMembersResult { fake.load() }
            return CountedRoom(fake).also { client.givenGetRoomResult(id, it) }
        }

        private val loader = object : MatrixMediaLoader {
            override suspend fun loadMediaContent(source: MediaSource, progressCallback: ProgressCallback?) = error("not here")
            override suspend fun loadMediaThumbnail(source: MediaSource, width: Long, height: Long): Result<ByteArray> = error("not here")
            override suspend fun downloadMediaFile(
                source: MediaSource,
                mimeType: String?,
                filename: String?,
                useCache: Boolean,
                progressCallback: ProgressCallback?,
            ): Result<MediaFile> =
                error("not here")
        }

        val preview = SpiralPostCode.Preview(
            SpiralAppArtifact("a".repeat(64), aSpiralAppManifest(), "export default () => null".encodeToByteArray(), isCompiled = false),
        ) {
            landingAsks++
            landing
        }

        fun session() = SpiralPostPreviewSession(
            preview = preview,
            client = client,
            posts = posts,
            clock = FakeSystemClock(epochMillisResult = 5_000),
            mediaLoader = loader,
            timeSource = scope.testTimeSource,
            context = ApplicationProvider.getApplicationContext(),
            bridge = FakeSpiralPostBridge(),
        )
    }

    /** A room that counts how often it is closed. */
    private class CountedRoom(val fake: FakeBaseRoom) : BaseRoom by fake {
        var closes = 0

        override fun destroy() {
            closes++
        }

        override fun close() = destroy()
    }

    private fun assertUnavailable(reply: String) {
        val json = Json.parseToJsonElement(reply).jsonObject
        assertThat(json.getValue("ok").jsonPrimitive.boolean).isFalse()
        assertThat(json.getValue("code").jsonPrimitive.content).isEqualTo("unavailable")
    }

    private fun data(reply: String): JsonObject {
        val json = Json.parseToJsonElement(reply).jsonObject
        assertThat(json.getValue("ok").jsonPrimitive.boolean).isTrue()
        return json.getValue("data").jsonObject
    }

    @Test
    fun `the app is told it is a preview, not a post`() = runTest {
        val session = Harness(this).session()
        session.start()
        val context = data(session.answer("app.context.read", "{}", FakeSpiralPostInstance()))
        assertThat(context.getValue("instanceId").jsonPrimitive.content).isEqualTo("preview")
        assertThat(context.getValue("isPreview").jsonPrimitive.boolean).isTrue()
        assertThat(context.getValue("userId").jsonPrimitive.content).isEqualTo(me.value)
        assertThat(context.keys).doesNotContain("roomId")
    }

    @Test
    fun `writes fold on the phone over the ones before them, as a post's would, and nothing is sent`() = runTest {
        val harness = Harness(this)
        val session = harness.session()
        session.start()
        assertThat(harness.readersMade).containsExactly(SpiralPostPreviewSession.PREVIEW_POST)
        assertThat(session.shared.value).isEqualTo(SpiralPostShared.Vouched("{}", 0, isReady = true))

        session.answer("state.shared.write", """{"op":{"set":{"path":"a","value":1}}}""", FakeSpiralPostInstance())
        session.answer("state.shared.write", """{"op":{"set":{"path":"b","value":2}}}""", FakeSpiralPostInstance())

        // The second write folds over the first, kept here: the crate's budget and numbers hold as they will on the post
        assertThat(harness.handed.map { list -> list.map { it.seq } }).containsExactly(emptyList<Long>(), listOf(1L)).inOrder()
        // Built as the post's action would be, for its size, under the preview's post that no event is
        assertThat(harness.built).containsExactly(SpiralPostPreviewSession.PREVIEW_POST to 1L, SpiralPostPreviewSession.PREVIEW_POST to 2L).inOrder()
        val read = data(session.answer("state.shared.read", "{}", FakeSpiralPostInstance()))
        assertThat(read.getValue("seq").jsonPrimitive.content).isEqualTo("2")
        assertThat(read.getValue("state").jsonObject.getValue("votes").jsonPrimitive.content).isEqualTo("2")
        // No room was asked for: the thread, the landing room, nothing is written to
        assertThat(harness.landingAsks).isEqualTo(0)
    }

    @Test
    fun `a write's summary is the crate's, read as touched with nobody joined, and the next write hands it whom it pinged`() = runTest {
        val harness = Harness(this)
        val session = harness.session()
        session.start()
        session.answer(
            "state.shared.write",
            """{"op":{"set":{"path":"a","value":1}},"summary":{"line":"Your move","notify":"ping","notify_users":["@bob:server.org"]}}""",
            FakeSpiralPostInstance(),
        )
        session.answer("state.shared.write", """{"op":{"set":{"path":"b","value":2}}}""", FakeSpiralPostInstance())
        val (first, second) = harness.reader.summaries
        assertThat(first.summaryJson).isEqualTo("""{"line":"Your move","notify":"ping","notify_users":["@bob:server.org"]}""")
        // A preview is the author's own, always touched; it pushes to nobody
        assertThat(first.touched).isTrue()
        assertThat(first.joined).isEmpty()
        assertThat(first.pending).isEmpty()
        assertThat(second.summaryJson).isNull()
        assertThat(second.touched).isTrue()
        // The first write on its way, with whom the crate said it pinged and the moves it answered
        assertThat(second.pending.single().mentions).containsExactly("@bob:server.org")
        assertThat(second.pending.single().answers).containsExactly("\$bobMoved")
        // Built with the crate's summary and mentions, not the app's
        assertThat(harness.builtWith.first()).isEqualTo("""{"line":"rewritten"}""" to listOf("@bob:server.org"))
    }

    @Test
    fun `a write the crate refuses is refused to the app and not kept`() = runTest {
        val harness = Harness(this)
        val session = harness.session()
        session.start()
        harness.refusal = SpiralWriteRefusal.TooManyActions
        val reply = Json.parseToJsonElement(session.answer("state.shared.write", """{"op":{"set":{"path":"a","value":1}}}""", FakeSpiralPostInstance()))
        assertThat(reply.jsonObject.getValue("code").jsonPrimitive.content).isEqualTo("full")
        harness.refusal = null
        session.answer("state.shared.write", """{"op":{"set":{"path":"a","value":1}}}""", FakeSpiralPostInstance())
        assertThat(harness.handed.last()).isEmpty()
    }

    @Test
    fun `a write whose op and summary are both bad gets the summary's refusal, its op never numbered, as a post's does`() = runTest {
        // The order agreed with iOS (posts crate P6) holds in a preview too: writeSummary, then prepareWrite
        val harness = Harness(this)
        val session = harness.session()
        session.start()
        harness.refusal = SpiralWriteRefusal.TooManyActions
        harness.summaryRefusal = SpiralWriteRefusal.NotASummary
        val reply = Json.parseToJsonElement(
            session.answer("state.shared.write", """{"op":{"set":{"path":"a","value":1}},"summary":{"notify":"ping"}}""", FakeSpiralPostInstance())
        ).jsonObject
        assertThat(reply.getValue("code").jsonPrimitive.content).isEqualTo("rejected")
        assertThat(reply.getValue("message").jsonPrimitive.content).isEqualTo("NotASummary")
        assertThat(harness.handed).isEmpty()
        assertThat(harness.built).isEmpty()
    }

    @Test
    fun `private and shared state are gone with the preview`() = runTest {
        val harness = Harness(this)
        val first = harness.session()
        first.start()
        first.answer("state.private.write", """{"state":{"sealed":"x"}}""", FakeSpiralPostInstance())
        assertThat(data(first.answer("state.private.read", "{}", FakeSpiralPostInstance())).getValue("state").jsonObject.keys).containsExactly("sealed")
        first.answer("state.shared.write", """{"op":{"set":{"path":"a","value":1}}}""", FakeSpiralPostInstance())
        first.stop()
        assertThat(harness.reader.isClosed).isTrue()

        val second = harness.session()
        second.start()
        assertThat(data(second.answer("state.private.read", "{}", FakeSpiralPostInstance())).getValue("state").jsonObject).isEmpty()
        second.answer("state.shared.write", """{"op":{"set":{"path":"b","value":1}}}""", FakeSpiralPostInstance())
        assertThat(harness.handed.last()).isEmpty()
        // Stopped, it answers nothing more
        val gone = Json.parseToJsonElement(first.answer("state.private.read", "{}", FakeSpiralPostInstance())).jsonObject
        assertThat(gone.getValue("code").jsonPrimitive.content).isEqualTo("gone")
    }

    @Test
    fun `its people are the landing room's, read when the app asks, not the thread's`() = runTest {
        val harness = Harness(this)
        val session = harness.session()
        session.start()
        assertThat(harness.landingAsks).isEqualTo(0)
        val members = data(session.answer("members.basic.read", "{}", FakeSpiralPostInstance())).getValue("members").jsonArray
        assertThat(members.map { it.jsonObject.getValue("userId").jsonPrimitive.content }).containsExactly("@me:server.org", "@bob:server.org")
        assertThat(harness.landingAsks).isEqualTo(1)
        session.stop()
    }

    @Test
    fun `a landing that can't be said is no answer, never nobody`() = runTest {
        val harness = Harness(this)
        harness.landing = Result.failure(IllegalStateException("the thread couldn't be read"))
        val session = harness.session()
        session.start()
        val reply = Json.parseToJsonElement(session.answer("members.basic.read", "{}", FakeSpiralPostInstance())).jsonObject
        assertThat(reply.getValue("ok").jsonPrimitive.boolean).isFalse()
        assertThat(reply.getValue("code").jsonPrimitive.content).isEqualTo("unavailable")
    }

    @Test
    fun `a roster whose load fails is no answer, never the person alone`() = runTest {
        val harness = Harness(this)
        // The real room's load never throws: it leaves the roster in Error, the cached members still there
        harness.lonely { givenRoomMembersState(RoomMembersState.Error(IllegalStateException("offline"), persistentListOf(aRoomMember(UserId(me.value))))) }
        val session = harness.session()
        session.start()
        assertUnavailable(session.answer("members.basic.read", "{}", FakeSpiralPostInstance()))
        session.stop()
    }

    @Test
    fun `a roster that doesn't land in time is no answer, and the app is told the people once it lands`() = runTest {
        val harness = Harness(this)
        val room = harness.lonely { givenRoomMembersState(RoomMembersState.Pending(persistentListOf(aRoomMember(UserId(me.value))))) }
        val session = harness.session()
        session.start()
        val pushes = mutableListOf<String>()
        backgroundScope.launch { session.membersChanges().toList(pushes) }
        assertUnavailable(session.answer("members.basic.read", "{}", FakeSpiralPostInstance()))
        assertThat(pushes).isEmpty()
        room.fake.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me.value)), aRoomMember(UserId("@bob:server.org")))))
        runCurrent()
        val told = Json.parseToJsonElement(pushes.single()).jsonObject.getValue("members").jsonArray
        assertThat(told.map { it.jsonObject.getValue("userId").jsonPrimitive.content }).containsExactly("@me:server.org", "@bob:server.org")
        session.stop()
    }

    @Test
    fun `a landing room this device doesn't have is no answer`() = runTest {
        val harness = Harness(this)
        harness.landing = Result.success(RoomId("!elsewhere:server.org"))
        val session = harness.session()
        session.start()
        assertUnavailable(session.answer("members.basic.read", "{}", FakeSpiralPostInstance()))
    }

    @Test
    fun `a landing room the person hasn't joined is no answer, and isn't kept`() = runTest {
        val harness = Harness(this)
        val room = harness.lonely(membership = CurrentUserMembership.LEFT)
        val session = harness.session()
        session.start()
        assertUnavailable(session.answer("members.basic.read", "{}", FakeSpiralPostInstance()))
        assertThat(room.closes).isEqualTo(1)
    }

    @Test
    fun `a room the draft no longer lands in stays open until the preview goes, as a read may still use it`() = runTest {
        val harness = Harness(this)
        val first = harness.lonely(id = RoomId("!first:server.org"))
        val second = harness.lonely(id = RoomId("!second:server.org"))
        harness.landing = Result.success(first.fake.roomId)
        val session = harness.session()
        session.start()
        session.answer("members.basic.read", "{}", FakeSpiralPostInstance())
        harness.landing = Result.success(second.fake.roomId)
        session.answer("members.basic.read", "{}", FakeSpiralPostInstance())
        assertThat(first.closes).isEqualTo(0)
        session.stop()
        assertThat(first.closes to second.closes).isEqualTo(1 to 1)
    }

    @Test
    fun `a draft moved to another room reads that room's roster, not the first room's`() = runTest {
        val harness = Harness(this)
        val first = harness.lonely(id = RoomId("!first:server.org"))
        // The second room's roster in hand is only the person; its load finds Bob
        val second = harness.lonely(id = RoomId("!second:server.org")) {
            givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me.value)), aRoomMember(UserId("@bob:server.org")))))
        }
        harness.landing = Result.success(first.fake.roomId)
        val session = harness.session()
        session.start()
        session.answer("members.basic.read", "{}", FakeSpiralPostInstance())
        harness.landing = Result.success(second.fake.roomId)
        val answer = session.answer("members.basic.read", "{}", FakeSpiralPostInstance())
        assertThat(answer).contains("@bob:server.org")
        session.stop()
    }

    @Test
    fun `the feel and the whole screen answer as a post's do`() = runTest {
        val session = Harness(this).session()
        session.start()
        val instance = FakeSpiralPostInstance(activation = SpiralPostActivation({ 0L }, FakeSpiralPostTouches(consumeForExpandResult = { true })))
        session.answer("ui.haptic", """{"strength":"light"}""", instance)
        session.answer("ui.expand", "{}", instance)
        assertThat(instance.haptics).hasSize(1)
        assertThat(instance.expands).isEqualTo(1)
    }
}
