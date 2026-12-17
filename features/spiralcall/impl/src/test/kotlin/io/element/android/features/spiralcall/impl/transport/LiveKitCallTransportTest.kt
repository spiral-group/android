/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.ListeningChannel
import io.element.android.features.spiralcall.core.SubscriptionPlan
import io.element.android.features.spiralcall.core.TrackKind
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import io.livekit.android.audio.NoAudioHandler
import io.livekit.android.e2ee.E2EEManager
import io.livekit.android.e2ee.E2EEState
import io.livekit.android.events.DisconnectReason
import io.livekit.android.events.RoomEvent
import io.livekit.android.room.Room
import io.livekit.android.room.RoomException
import io.livekit.android.room.participant.AudioTrackPublishOptions
import io.livekit.android.room.participant.ConnectionQuality
import io.livekit.android.room.participant.Participant
import io.livekit.android.room.participant.RemoteParticipant
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.DataPublishReliability
import io.livekit.android.room.track.LocalAudioTrack
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.TrackException
import io.livekit.android.room.track.VideoCaptureParameter
import io.livekit.android.room.track.VideoQuality
import io.mockk.CapturingSlot
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import livekit.org.webrtc.RtpParameters
import org.junit.Test
import java.util.Collections
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.minutes
import io.element.android.features.spiralcall.core.ConnectionQuality as CoreQuality

/**
 * K1–K3 § 4.5 K2b-2: the transport against a fake room and LiveKit's own event types. One test per row of W7 § 4.8's map,
 * then publishing, the muted microphone's converge, keys, the subscription walk, layers, holds and encryption health.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveKitCallTransportTest {
    // region The link (W7 § 4.8: state from the room, events only say "look again")

    @Test
    fun `a full reconnect is reconnecting then connected, and the first connect is no event`() = runTest {
        val h = Harness(this)
        h.connect()
        assertThat(h.events).isEmpty()

        h.room.state.value = Room.State.RECONNECTING
        h.room.post(RoomEvent.Reconnecting(anyRoom))
        h.room.state.value = Room.State.CONNECTED
        h.room.post(RoomEvent.Reconnected(anyRoom))

        assertThat(h.connectionChanges()).containsExactly(LinkState.RECONNECTING, LinkState.CONNECTED).inOrder()
    }

    @Test
    fun `a resume is reconnecting while the room stays connected`() = runTest {
        val h = Harness(this)
        h.connect()

        h.room.isResuming.value = true
        h.room.isResuming.value = false

        assertThat(h.connectionChanges()).containsExactly(LinkState.RECONNECTING, LinkState.CONNECTED).inOrder()
        assertThat(h.room.state.value).isEqualTo(Room.State.CONNECTED)
    }

    @Test
    fun `a resume that turns into a full reconnect is one reconnecting`() = runTest {
        val h = Harness(this)
        h.connect()

        h.room.isResuming.value = true
        h.room.state.value = Room.State.RECONNECTING
        h.room.isResuming.value = false
        h.room.state.value = Room.State.CONNECTED

        assertThat(h.connectionChanges()).containsExactly(LinkState.RECONNECTING, LinkState.CONNECTED).inOrder()
    }

    @Test
    fun `an overtaking Reconnected doesn't leave the call reconnecting`() = runTest {
        // LiveKit posts each event in its own coroutine: Reconnected can arrive before Reconnecting
        val eager = Harness(this)
        eager.connect()
        eager.room.state.value = Room.State.RECONNECTING
        eager.room.state.value = Room.State.CONNECTED
        eager.room.post(RoomEvent.Reconnected(anyRoom))
        eager.room.post(RoomEvent.Reconnecting(anyRoom))
        assertThat(eager.connectionChanges()).containsExactly(LinkState.RECONNECTING, LinkState.CONNECTED).inOrder()

        // The same, with the session reading everything after it happened: the room says connected, so nothing changed
        val late = Harness(this, collectEagerly = false)
        late.connect()
        late.room.state.value = Room.State.RECONNECTING
        late.room.state.value = Room.State.CONNECTED
        late.room.post(RoomEvent.Reconnected(anyRoom))
        late.room.post(RoomEvent.Reconnecting(anyRoom))
        late.startCollecting()
        assertThat(late.connectionChanges()).isEmpty()
        assertThat(late.events).containsExactly(TransportEvent.Changed, TransportEvent.Changed)
    }

    @Test
    fun `a reconnect not seen from connected isn't an event`() = runTest {
        val h = Harness(this)
        h.room.state.value = Room.State.RECONNECTING
        h.room.state.value = Room.State.CONNECTED
        assertThat(h.connectionChanges()).isEmpty()
    }

    @Test
    fun `a reconnect that begins before the room was first read after connect is still reconnecting`() = runTest {
        val h = Harness(this, collectEagerly = false)
        h.room.onConnect = {
            h.room.state.value = Room.State.CONNECTED
            h.room.state.value = Room.State.RECONNECTING
        }
        h.connect()
        h.startCollecting()
        h.room.state.value = Room.State.CONNECTED
        assertThat(h.connectionChanges()).containsExactly(LinkState.RECONNECTING, LinkState.CONNECTED).inOrder()
    }

    @Test
    fun `what is still buffered at release drains to nothing`() = runTest {
        val h = Harness(this, collectEagerly = false)
        h.publishesMicrophone()
        coEvery { h.local.mock.publishData(any(), any(), any(), any()) } returns Result.success(Unit)
        h.connect()
        h.transport.setMicrophone(false)
        h.transport.announceHold(true)
        h.local.microphone = null
        h.room.post(RoomEvent.Reconnected(anyRoom))
        h.room.post(RoomEvent.ParticipantConnected(anyRoom, remoteParticipant(PEER)))

        h.transport.release()
        h.startCollecting()
        settle()

        assertThat(h.events).isEmpty()
        assertThat(h.publishes).isEqualTo(1)
        coVerify(exactly = 1) { h.local.mock.publishData(any(), any(), any(), any()) }
    }

    // endregion

    // region Drops

    @Test
    fun `our own disconnect is no drop`() = runTest {
        val h = Harness(this)
        h.connect()
        h.room.post(RoomEvent.Disconnected(anyRoom, null, DisconnectReason.CLIENT_INITIATED))
        assertThat(h.events).isEmpty()
    }

    @Test
    fun `a failed connect's JOIN_FAILURE is no drop`() = runTest {
        val h = Harness(this)
        h.connect()
        h.room.post(RoomEvent.Disconnected(anyRoom, null, DisconnectReason.JOIN_FAILURE))
        assertThat(h.events).isEmpty()
    }

    @Test
    fun `every other disconnect reason is a drop`() = runTest {
        val drops = DisconnectReason.entries - DisconnectReason.CLIENT_INITIATED - DisconnectReason.JOIN_FAILURE
        assertThat(drops).contains(DisconnectReason.ROOM_DELETED)
        for (reason in drops) {
            val h = Harness(this)
            h.connect()
            h.room.post(RoomEvent.Disconnected(anyRoom, null, reason))
            assertThat(h.events).containsExactly(TransportEvent.Lost(reason.name))
        }
    }

    @Test
    fun `a disconnect during a connect is the connect's failure, not a drop`() = runTest {
        val h = Harness(this)
        h.room.onConnect = {
            h.room.post(RoomEvent.Disconnected(anyRoom, null, DisconnectReason.SERVER_SHUTDOWN))
            // The room's scope is cancelled when it leaves: connect throws a cancellation of LiveKit's
            throw CancellationException("room left")
        }
        assertThat(h.connectFailure()).isInstanceOf(TransportException.ConnectionFailed::class.java)
        assertThat(h.events).isEmpty()
    }

    // endregion

    // region Connect

    @Test
    fun `connects with no auto-subscription`() = runTest {
        val h = Harness(this)
        h.connect()
        assertThat(h.room.connectOptions?.autoSubscribe).isFalse()
    }

    @Test
    fun `a 404 from the validate endpoint is room not found, any other refusal a failure`() = runTest {
        val notFound = Harness(this)
        notFound.room.onConnect = { throw RoomException.ConnectException("no room", null, 404) }
        assertThat(notFound.connectFailure()).isInstanceOf(TransportException.RoomNotFound::class.java)

        val refused = Harness(this)
        refused.room.onConnect = { throw RoomException.ConnectException("refused", null, 401) }
        assertThat(refused.connectFailure()).isInstanceOf(TransportException.ConnectionFailed::class.java)

        val noResponse = Harness(this)
        noResponse.room.onConnect = { throw RoomException.ConnectException("network", null, null) }
        assertThat(noResponse.connectFailure()).isInstanceOf(TransportException.ConnectionFailed::class.java)
    }

    @Test
    fun `a room that isn't disconnected is a failure`() = runTest {
        val h = Harness(this)
        h.room.onConnect = { throw IllegalStateException("Room.connect attempted while room is not disconnected!") }
        assertThat(h.connectFailure()).isInstanceOf(TransportException.ConnectionFailed::class.java)
    }

    @Test
    fun `LiveKit's cancellation after the room was deleted is room not found`() = runTest {
        val h = Harness(this)
        h.room.onConnect = {
            h.room.post(RoomEvent.Disconnected(anyRoom, null, DisconnectReason.ROOM_DELETED))
            throw CancellationException("room deleted")
        }
        assertThat(h.connectFailure()).isInstanceOf(TransportException.RoomNotFound::class.java)
    }

    @Test
    fun `the caller's own cancellation is rethrown as it is`() = runTest {
        val h = Harness(this)
        h.room.onConnect = { awaitCancellation() }
        var thrown: Throwable? = null
        val caller = launch {
            try {
                h.transport.connect(credentials())
            } catch (e: Throwable) {
                thrown = e
                throw e
            }
        }
        runCurrent()
        caller.cancel()
        caller.join()
        assertThat(thrown).isInstanceOf(CancellationException::class.java)
        assertThat(thrown).isNotInstanceOf(TransportException::class.java)
    }

    @Test
    fun `FailedToConnect is the connect's to report, not an event`() = runTest {
        val h = Harness(this)
        h.room.post(RoomEvent.FailedToConnect(anyRoom, Exception("x")))
        assertThat(h.events).isEmpty()
    }

    @Test
    fun `credentials for another identity fail before anything connects`() = runTest {
        val h = Harness(this)
        val failure = failureOf { h.transport.connect(credentials(identity = "@other:example.org:DEVICE")) }
        assertThat(failure).isInstanceOf(TransportException.ConnectionFailed::class.java)
        assertThat(h.room.calls).isEmpty()
    }

    @Test
    fun `a connection under another identity is put back and fails`() = runTest {
        val h = Harness(this)
        h.local.identity = "@other:example.org:DEVICE"
        assertThat(h.connectFailure()).isInstanceOf(TransportException.ConnectionFailed::class.java)
        assertThat(h.room.calls).containsExactly("connect", "disconnect").inOrder()
    }

    @Test
    fun `no failure names the url or the token`() = runTest {
        val h = Harness(this)
        h.room.onConnect = { throw RoomException.ConnectException("wss://sfu.example.org/rtc?access_token=SECRET", null, 500) }
        val failure = h.connectFailure()
        assertThat(failure?.message).doesNotContain("SECRET")
        assertThat(failure?.cause).isNull()
    }

    // endregion

    // region Events that only change the snapshot

    @Test
    fun `every event the snapshot depends on is one Changed`() = runTest {
        val h = Harness(this)
        val participant = remoteParticipant(PEER)
        val publication = TestPublication("TR_A").mock
        val track = mockk<Track>(relaxed = true)
        val changing = listOf(
            RoomEvent.Reconnecting(anyRoom),
            RoomEvent.ParticipantConnected(anyRoom, participant),
            RoomEvent.ParticipantDisconnected(anyRoom, participant),
            RoomEvent.TrackPublished(anyRoom, publication, participant),
            RoomEvent.TrackUnpublished(anyRoom, publication, participant),
            RoomEvent.TrackSubscribed(anyRoom, track, publication, participant),
            RoomEvent.TrackUnsubscribed(anyRoom, track, publication, participant),
            RoomEvent.TrackSubscriptionFailed(anyRoom, "TR_A", Exception("x"), participant),
            RoomEvent.TrackMuted(anyRoom, publication, participant),
            RoomEvent.TrackUnmuted(anyRoom, publication, participant),
            RoomEvent.ActiveSpeakersChanged(anyRoom, listOf(participant)),
            RoomEvent.ParticipantAttributesChanged(anyRoom, participant, emptyMap(), emptyMap()),
            RoomEvent.TrackStreamStateChanged(anyRoom, publication, Track.StreamState.ACTIVE),
            RoomEvent.ConnectionQualityChanged(anyRoom, participant, ConnectionQuality.GOOD),
        )
        for (event in changing) {
            h.events.clear()
            h.room.post(event)
            assertWithMessage(event.javaClass.simpleName).that(h.events).containsExactly(TransportEvent.Changed)
        }
    }

    @Test
    fun `events that show nothing we read are no event`() = runTest {
        val h = Harness(this)
        h.room.post(RoomEvent.Connected(anyRoom))
        h.room.post(RoomEvent.RoomMetadataChanged(anyRoom, "new", "old"))
        h.room.post(RoomEvent.ParticipantNameChanged(anyRoom, remoteParticipant(PEER), "Name"))
        assertThat(h.events).isEmpty()
    }

    @Test
    fun `the snapshot is iOS's, field for field`() = runTest {
        val h = Harness(this)
        val microphone = TestPublication("TR_MIC").apply { isDesired = true }
        val camera = TestPublication("TR_CAM", name = "", kind = Track.Kind.VIDEO, source = Track.Source.CAMERA).apply { isMuted = true }
        val unknown = TestPublication("TR_DATA", kind = Track.Kind.UNRECOGNIZED)
        val peer = remoteParticipant(PEER, microphone, camera, unknown)
        every { peer.isSpeaking } returns true
        every { peer.isCameraEnabled } returns false
        every { peer.connectionQuality } returns ConnectionQuality.POOR
        every { peer.attributes } returns mapOf("a" to "b")
        val agent = remoteParticipant(AGENT, kind = Participant.Kind.AGENT)
        h.room.remoteParticipants = listOf(peer, agent)

        val snapshot = h.transport.snapshot()

        assertThat(snapshot.localIdentity).isEqualTo(OWN)
        assertThat(snapshot.participants).containsExactly(
            TransportParticipant(PEER, isSpeaking = true, isAudioEnabled = true, connectionQuality = CoreQuality.POOR, attributes = mapOf("a" to "b")),
            TransportParticipant(AGENT, isAgent = true),
        )
        assertThat(snapshot.tracks).containsExactly(
            TransportTrack(PEER, "microphone", isSubscribed = true, kind = TrackKind.AUDIO, trackId = "TR_MIC", source = TrackSource.MICROPHONE),
            TransportTrack(PEER, "", kind = TrackKind.VIDEO, trackId = "TR_CAM", source = TrackSource.CAMERA, isMuted = true),
        )
        assertThat(snapshot.identitiesWithEncryptionFailure).isEmpty()
    }

    // endregion

    // region A stream the SFU paused (C4): LiveKit starts every track PAUSED, and drops an update that comes before it is attached

    @Test
    fun `a new track that starts paused is not said paused`() = runTest {
        val h = Harness(this)
        val camera = cameraPublication(Track.StreamState.PAUSED)
        h.room.remoteParticipants = listOf(remoteParticipant(PEER, camera))
        assertThat(h.transport.snapshot().cameraPaused()).isFalse()
    }

    @Test
    fun `once it streamed, a paused track is said paused, and streaming again it isn't`() = runTest {
        val h = Harness(this)
        val camera = cameraPublication(Track.StreamState.ACTIVE)
        h.room.remoteParticipants = listOf(remoteParticipant(PEER, camera))
        assertThat(h.transport.snapshot().cameraPaused()).isFalse()
        camera.streamState = Track.StreamState.PAUSED
        assertThat(h.transport.snapshot().cameraPaused()).isTrue()
        camera.streamState = Track.StreamState.ACTIVE
        assertThat(h.transport.snapshot().cameraPaused()).isFalse()
    }

    @Test
    fun `a track that streamed between two snapshots, as its event said, is said paused once paused`() = runTest {
        val h = Harness(this)
        val camera = cameraPublication(Track.StreamState.PAUSED)
        h.room.remoteParticipants = listOf(remoteParticipant(PEER, camera))
        h.room.post(RoomEvent.TrackStreamStateChanged(anyRoom, camera.publication.mock, Track.StreamState.ACTIVE))
        assertThat(h.transport.snapshot().cameraPaused()).isTrue()
    }

    @Test
    fun `a track that never got an update stays not paused, whatever else happens`() = runTest {
        val h = Harness(this)
        val camera = cameraPublication(Track.StreamState.PAUSED)
        val peer = remoteParticipant(PEER, camera)
        h.room.remoteParticipants = listOf(peer)
        h.room.post(RoomEvent.TrackMuted(anyRoom, camera.publication.mock, peer))
        h.room.post(RoomEvent.TrackStreamStateChanged(anyRoom, camera.publication.mock, Track.StreamState.PAUSED))
        repeat(3) { assertThat(h.transport.snapshot().cameraPaused()).isFalse() }
    }

    @Test
    fun `a resubscribed track starts afresh, its first paused not said`() = runTest {
        val h = Harness(this)
        val camera = cameraPublication(Track.StreamState.ACTIVE)
        h.room.remoteParticipants = listOf(remoteParticipant(PEER, camera))
        h.transport.snapshot()
        // Unsubscribed and subscribed again between two snapshots: a new track, starting PAUSED as LiveKit's do
        camera.replaceTrack(Track.StreamState.PAUSED)
        assertThat(h.transport.snapshot().cameraPaused()).isFalse()
    }

    /** A peer's camera publication whose track's stream state a test sets. */
    private class StreamingCamera(state: Track.StreamState) {
        val publication = TestPublication("TR_CAM", name = "", kind = Track.Kind.VIDEO, source = Track.Source.CAMERA).apply { isDesired = true }
        var streamState = state

        init {
            replaceTrack(state)
        }

        fun replaceTrack(state: Track.StreamState) {
            streamState = state
            publication.track = mockk<Track>(relaxed = true) { every { streamState } answers { this@StreamingCamera.streamState } }
        }
    }

    private fun cameraPublication(state: Track.StreamState) = StreamingCamera(state)

    private fun remoteParticipant(identity: String, camera: StreamingCamera) = remoteParticipant(identity, camera.publication)

    private fun TransportSnapshot.cameraPaused() = tracks.single { it.trackId == "TR_CAM" }.isStreamPaused

    // endregion

    // region Hold (W7 § 5.4)

    @Test
    fun `a hold is announced as the iPhone's JSON, reliably, on spiral hold`() = runTest {
        val h = Harness(this)
        val data = slot<ByteArray>()
        val reliability = slot<DataPublishReliability>()
        val topic = slot<String>()
        coEvery { h.local.mock.publishData(capture(data), capture(reliability), capture(topic), any()) } returns Result.success(Unit)

        h.transport.announceHold(true)

        assertThat(data.captured.decodeToString()).isEqualTo("""{"held":true}""")
        assertThat(reliability.captured).isEqualTo(DataPublishReliability.RELIABLE)
        assertThat(topic.captured).isEqualTo("spiral.hold")
    }

    @Test
    fun `a peer's hold shows on it, and its resume clears it`() = runTest {
        val h = Harness(this)
        val peer = remoteParticipant(PEER)
        h.room.remoteParticipants = listOf(peer)

        h.room.post(hold(peer, """{"held":true}"""))
        assertThat(h.events).containsExactly(TransportEvent.Changed)
        assertThat(h.transport.snapshot().participants.single().isOnHold).isTrue()

        h.room.post(hold(peer, """{"held":false}"""))
        assertThat(h.transport.snapshot().participants.single().isOnHold).isFalse()
    }

    @Test
    fun `holds from agents, undecodable ones and other topics are ignored`() = runTest {
        val h = Harness(this)
        val peer = remoteParticipant(PEER)
        val agent = remoteParticipant(AGENT, kind = Participant.Kind.AGENT)
        h.room.remoteParticipants = listOf(peer, agent)

        h.room.post(hold(agent, """{"held":true}"""))
        h.room.post(hold(peer, """{"held":"true"}"""))
        h.room.post(hold(peer, "held"))
        h.room.post(hold(peer, """{"held":true}""", topic = "other"))
        h.room.post(hold(null, """{"held":true}"""))

        assertThat(h.events).isEmpty()
        assertThat(h.transport.snapshot().participants.none { it.isOnHold }).isTrue()
    }

    @Test
    fun `the hold message decodes only a boolean`() {
        assertThat(HoldMessage.decode("""{"held":true}""".toByteArray())).isTrue()
        assertThat(HoldMessage.decode("""{"held":false}""".toByteArray())).isFalse()
        assertThat(HoldMessage.decode("""{"held":"true"}""".toByteArray())).isNull()
        assertThat(HoldMessage.decode("""{}""".toByteArray())).isNull()
        assertThat(HoldMessage.decode("""[true]""".toByteArray())).isNull()
        assertThat(HoldMessage.decode(byteArrayOf(0xC3.toByte(), 0x28))).isNull()
        assertThat(HoldMessage.encode(false).decodeToString()).isEqualTo("""{"held":false}""")
    }

    @Test
    fun `holds are forgotten when the peer leaves, on a full reconnect and on connect`() = runTest {
        val h = Harness(this)
        val peer = remoteParticipant(PEER)
        val other = remoteParticipant(OTHER)
        h.room.remoteParticipants = listOf(peer, other)
        h.connect()

        h.room.post(hold(peer, """{"held":true}"""))
        h.room.post(hold(other, """{"held":true}"""))
        h.room.post(RoomEvent.ParticipantDisconnected(anyRoom, peer))
        assertThat(h.heldIdentities()).containsExactly(OTHER)

        h.room.post(RoomEvent.Reconnected(anyRoom))
        assertThat(h.heldIdentities()).isEmpty()

        h.room.post(hold(other, """{"held":true}"""))
        h.transport.disconnect()
        h.connect()
        assertThat(h.heldIdentities()).isEmpty()
    }

    @Test
    fun `while held, a joiner and a full reconnect get the hold again`() = runTest {
        val h = Harness(this)
        val sent = mutableListOf<String>()
        coEvery { h.local.mock.publishData(any(), any(), any(), any()) } answers {
            sent += firstArg<ByteArray>().decodeToString()
            Result.success(Unit)
        }
        h.transport.announceHold(true)
        h.room.post(RoomEvent.ParticipantConnected(anyRoom, remoteParticipant(PEER)))
        runCurrent()
        h.room.post(RoomEvent.Reconnected(anyRoom))
        runCurrent()
        assertThat(sent).containsExactly("""{"held":true}""", """{"held":true}""", """{"held":true}""")

        h.transport.announceHold(false)
        h.room.post(RoomEvent.ParticipantConnected(anyRoom, remoteParticipant(OTHER)))
        runCurrent()
        assertThat(sent.last()).isEqualTo("""{"held":false}""")
        assertThat(sent).hasSize(4)
    }

    @Test
    fun `a failed hold announcement is no failure of the call`() = runTest {
        val h = Harness(this)
        coEvery { h.local.mock.publishData(any(), any(), any(), any()) } returns Result.failure(IllegalStateException("not connected"))
        h.transport.announceHold(true)
        coVerify { h.local.mock.publishData(any(), any(), any(), any()) }
    }

    // endregion

    // region Encryption health (W7 § 4.7)

    @Test
    fun `a failing remote track marks its identity until it heals or goes`() = runTest {
        val h = Harness(this)
        val audio = TestPublication("TR_A")
        val video = TestPublication("TR_V", kind = Track.Kind.VIDEO, source = Track.Source.CAMERA)
        val peer = remoteParticipant(PEER, audio, video)
        h.room.remoteParticipants = listOf(peer)

        h.room.post(e2ee(peer, audio, E2EEState.MISSING_KEY))
        assertThat(h.events).containsExactly(TransportEvent.Changed)
        assertThat(h.transport.snapshot().identitiesWithEncryptionFailure).containsExactly(PEER)

        // Any live track of theirs failing counts for them
        h.room.post(e2ee(peer, video, E2EEState.DECRYPTION_FAILED))
        h.room.post(e2ee(peer, audio, E2EEState.OK))
        assertThat(h.transport.snapshot().identitiesWithEncryptionFailure).containsExactly(PEER)

        // The failing publication goes: so does its failure
        h.room.remoteParticipants = listOf(remoteParticipant(PEER, audio))
        assertThat(h.transport.snapshot().identitiesWithEncryptionFailure).isEmpty()
    }

    @Test
    fun `NEW, OK and KEY_RATCHETED are healthy, the other states not`() = runTest {
        val healthy = setOf(E2EEState.NEW, E2EEState.OK, E2EEState.KEY_RATCHETED)
        for (state in E2EEState.entries) {
            val h = Harness(this)
            val audio = TestPublication("TR_A")
            val peer = remoteParticipant(PEER, audio)
            h.room.remoteParticipants = listOf(peer)
            h.room.post(e2ee(peer, audio, state))
            val failing = h.transport.snapshot().identitiesWithEncryptionFailure
            assertWithMessage(state.name).that(failing.isEmpty()).isEqualTo(state in healthy)
        }
    }

    @Test
    fun `our own sender's failure is ours, not a peer's, until it heals or goes`() = runTest {
        val h = Harness(this)
        val own = localPublication(sid = "TR_OWN")
        h.local.microphone = own
        h.room.post(RoomEvent.TrackE2EEStateEvent(anyRoom, mockk(relaxed = true), own, h.local.mock, E2EEState.ENCRYPTION_FAILED))
        assertThat(h.events).containsExactly(TransportEvent.Changed)
        assertThat(h.transport.snapshot().isLocalEncryptionFailing).isTrue()
        assertThat(h.transport.snapshot().identitiesWithEncryptionFailure).isEmpty()

        h.room.post(RoomEvent.TrackE2EEStateEvent(anyRoom, mockk(relaxed = true), own, h.local.mock, E2EEState.OK))
        assertThat(h.transport.snapshot().isLocalEncryptionFailing).isFalse()

        // A failing sender that goes takes its failure with it
        h.room.post(RoomEvent.TrackE2EEStateEvent(anyRoom, mockk(relaxed = true), own, h.local.mock, E2EEState.MISSING_KEY))
        h.local.microphone = null
        assertThat(h.transport.snapshot().isLocalEncryptionFailing).isFalse()
    }

    // endregion

    // region Microphone (K1–K3 § 0.5, § 0.6)

    @Test
    fun `the first microphone is its own publish, named microphone`() = runTest {
        val h = Harness(this)
        val options = slot<AudioTrackPublishOptions>()
        val track = h.publishesMicrophone(options)
        h.connect()

        h.transport.setMicrophone(true)

        assertThat(options.captured.name).isEqualTo("microphone")
        verify { track.enabled = true }
        assertThat(h.local.microphone?.muted).isFalse()
    }

    @Test
    fun `a muted first microphone is published, then muted`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()

        h.transport.setMicrophone(false)

        verify { track.enabled = false }
        assertThat(h.local.microphone).isNotNull()
        assertThat(h.local.microphone?.muted).isTrue()
    }

    @Test
    fun `a refused publish or a missing permission is MicrophoneUnavailable`() = runTest {
        val refused = Harness(this)
        every { refused.local.mock.getOrCreateDefaultAudioTrack() } returns mockk(relaxed = true)
        coEvery { refused.local.mock.publishAudioTrack(any(), any(), any()) } returns false
        refused.connect()
        assertThat(failureOf { refused.transport.setMicrophone(true) })
            .isInstanceOf(TransportException.MicrophoneUnavailable::class.java)

        val noPermission = Harness(this)
        every { noPermission.local.mock.getOrCreateDefaultAudioTrack() } throws SecurityException("RECORD_AUDIO")
        noPermission.connect()
        assertThat(failureOf { noPermission.transport.setMicrophone(true) })
            .isInstanceOf(TransportException.MicrophoneUnavailable::class.java)
    }

    @Test
    fun `with a publication the microphone is muted through LiveKit, and a refusal throws`() = runTest {
        val h = Harness(this)
        h.connect()
        h.local.microphone = localPublication()
        coEvery { h.local.mock.setMicrophoneEnabled(false) } returns true
        h.transport.setMicrophone(false)
        coVerify(exactly = 0) { h.local.mock.publishAudioTrack(any(), any(), any()) }

        coEvery { h.local.mock.setMicrophoneEnabled(true) } returns false
        assertThat(failureOf { h.transport.setMicrophone(true) })
            .isInstanceOf(TransportException.MicrophoneUnavailable::class.java)
    }

    @Test
    fun `after a full reconnect a muted microphone LiveKit dropped is published again, and looked for again`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(false)
        assertThat(h.publishes).isEqualTo(1)

        // LiveKit doesn't republish a muted track after a full reconnect
        h.local.microphone = null
        h.room.post(RoomEvent.Reconnected(anyRoom))
        runCurrent()
        assertThat(h.publishes).isEqualTo(2)
        assertThat(h.local.microphone?.muted).isTrue()

        // Its own republish, which runs after Reconnected, unpublishes it once more
        h.local.microphone = null
        advanceTimeBy(500)
        runCurrent()
        assertThat(h.publishes).isEqualTo(3)
        assertThat(h.local.microphone?.muted).isTrue()

        settle()
        assertThat(h.publishes).isEqualTo(3)
    }

    @Test
    fun `a live microphone across a full reconnect is LiveKit's to republish, one publish and a live track`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        assertThat(h.publishes).isEqualTo(1)

        h.fullReconnect()
        advanceTimeBy(10_000)
        runCurrent()
        // LiveKit's republish is still under way, within its deadline: nothing of ours may publish the same track
        assertThat(h.publishes).isEqualTo(1)

        h.liveKitRepublishes(track, isMuted = false)
        settle()
        assertThat(h.publishes).isEqualTo(1)
        verify(exactly = 0) { track.stop() }
        verify(exactly = 0) { track.enabled = false }
        assertThat(h.local.microphone?.muted).isFalse()
    }

    @Test
    fun `a mute during a full reconnect is kept, heard at once, and applied once LiveKit has republished`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)

        h.room.state.value = Room.State.RECONNECTING
        h.local.microphone = null
        assertThat(failureOf { h.transport.setMicrophone(false) }).isNull()
        assertThat(h.publishes).isEqualTo(1)
        verify { track.enabled = false }

        // LiveKit republishes what it set aside, live as it was
        h.room.state.value = Room.State.CONNECTED
        h.room.post(RoomEvent.Reconnected(anyRoom))
        h.liveKitRepublishes(track, isMuted = false)
        settle()
        assertThat(h.local.microphone?.muted).isTrue()

        h.transport.setMicrophone(true)
        assertThat(h.local.microphone?.muted).isFalse()
        verify { track.enabled = true }
        assertThat(h.publishes).isEqualTo(1)
    }

    @Test
    fun `an enable after a disable makes the track live, whatever the publication already said`() = runTest {
        val h = Harness(this)
        h.connect()
        val track = mockk<LocalAudioTrack>(relaxed = true)
        // A live publication over a track that was muted underneath it
        h.local.microphone = localPublication(track = track, isMuted = false)
        h.transport.setMicrophone(true)
        verify { track.enabled = true }
    }

    @Test
    fun `a republish LiveKit lost leaves the microphone to ours`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        h.fullReconnect()
        runCurrent()
        assertThat(h.publishes).isEqualTo(1)

        h.room.post(RoomEvent.TrackPublicationFailed(anyRoom, track, h.local.mock, TrackException.PublishException("lost")))
        runCurrent()
        assertThat(h.publishes).isEqualTo(2)
        assertThat(h.local.microphone?.muted).isFalse()
    }

    @Test
    fun `a muted microphone waits for LiveKit to republish a live camera first`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        val cameraTrack = h.publishesCamera()
        h.connect()
        h.transport.setMicrophone(false)
        h.transport.setCamera(true)

        h.fullReconnect()
        runCurrent()
        assertThat(h.publishes).isEqualTo(1)

        h.liveKitRepublishesCamera(cameraTrack, isMuted = false)
        runCurrent()
        assertThat(h.publishes).isEqualTo(2)
        assertThat(h.local.microphone?.muted).isTrue()
    }

    @Test
    fun `the microphone waits between the room's connected state and LiveKit's Reconnected`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(false)

        // LiveKit sets CONNECTED before it posts Reconnected, and its republish follows that
        h.room.state.value = Room.State.RECONNECTING
        h.local.microphone = null
        h.room.state.value = Room.State.CONNECTED
        h.transport.setMicrophone(true)
        assertThat(h.publishes).isEqualTo(1)

        h.room.post(RoomEvent.Reconnected(anyRoom))
        runCurrent()
        assertThat(h.publishes).isEqualTo(2)
        assertThat(h.local.microphone?.muted).isFalse()
    }

    @Test
    fun `a mute and an unmute while LiveKit's republish is pending are kept, and the last one applied`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        h.fullReconnect()

        h.transport.setMicrophone(false)
        h.transport.setMicrophone(true)
        assertThat(h.publishes).isEqualTo(1)
        coVerify(exactly = 0) { h.local.mock.setMicrophoneEnabled(any()) }
        verify { track.enabled = false }

        h.liveKitRepublishes(track, isMuted = false)
        settle()
        assertThat(h.publishes).isEqualTo(1)
        assertThat(h.local.microphone?.muted).isFalse()
        verifyOrder {
            track.enabled = false
            track.enabled = true
        }
    }

    @Test
    fun `a republish LiveKit never reports is given up past its deadline`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        h.fullReconnect()

        // One track: LiveKit's 20 s ICE wait, its 20 s add-track wait, and a margin
        advanceTimeBy(44_000)
        runCurrent()
        assertThat(h.publishes).isEqualTo(1)
        advanceTimeBy(2_000)
        runCurrent()
        assertThat(h.publishes).isEqualTo(2)
    }

    @Test
    fun `LiveKit's republish reported before its Reconnected still counts`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)

        h.room.state.value = Room.State.RECONNECTING
        h.local.microphone = null
        h.room.state.value = Room.State.CONNECTED
        // Each event in its own coroutine: TrackPublished overtakes Reconnected
        h.liveKitRepublishes(track, isMuted = false)
        h.transport.setMicrophone(false)
        h.room.post(RoomEvent.Reconnected(anyRoom))
        runCurrent()

        assertThat(h.local.microphone?.muted).isTrue()
        assertThat(h.publishes).isEqualTo(1)
    }

    @Test
    fun `after a reconnect whose publishes all failed, the next reconnect has nothing of LiveKit's to wait for`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)

        h.fullReconnect()
        h.failsPublish = true
        h.room.post(RoomEvent.TrackPublicationFailed(anyRoom, track, h.local.mock, TrackException.PublishException("lost")))
        settle()
        assertThat(h.local.microphone).isNull()

        h.failsPublish = false
        val before = h.publishes
        h.fullReconnect()
        runCurrent()
        assertThat(h.publishes).isEqualTo(before + 1)
        assertThat(h.local.microphone?.muted).isFalse()
    }

    @Test
    fun `a video publish that fails for another source isn't the camera's`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.publishesCamera()
        h.connect()
        h.transport.setMicrophone(false)
        h.transport.setCamera(true)
        h.fullReconnect()

        val screenShare = mockk<LocalVideoTrack>(relaxed = true)
        h.room.post(RoomEvent.TrackPublicationFailed(anyRoom, screenShare, h.local.mock, TrackException.PublishException("share")))
        runCurrent()
        // Still LiveKit's camera to come first
        assertThat(h.publishes).isEqualTo(1)
    }

    @Test
    fun `a disconnect or a lost link while LiveKit's republish is pending ends the wait`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        h.fullReconnect()
        h.transport.disconnect()
        h.local.microphone = null
        h.connect()
        h.transport.setMicrophone(true)
        assertThat(h.publishes).isEqualTo(2)

        h.fullReconnect()
        h.room.state.value = Room.State.DISCONNECTED
        h.room.post(RoomEvent.Disconnected(anyRoom, null, DisconnectReason.SERVER_SHUTDOWN))
        settle()
        assertThat(h.publishes).isEqualTo(2)
        h.local.microphone = null
        h.connect()
        h.transport.setMicrophone(true)
        assertThat(h.publishes).isEqualTo(3)
    }

    @Test
    fun `a microphone the server unpublished or muted isn't one LiveKit republishes`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        val publication = h.local.microphone!!
        h.local.microphone = null
        h.room.post(RoomEvent.TrackUnpublished(anyRoom, publication, h.local.mock))

        h.fullReconnect()
        runCurrent()
        // Nothing of LiveKit's to wait for: ours publishes at once
        assertThat(h.publishes).isEqualTo(2)

        h.local.microphone?.let { h.room.post(RoomEvent.TrackMuted(anyRoom, it, h.local.mock)) }
        h.local.microphone = null
        h.fullReconnect()
        runCurrent()
        assertThat(h.publishes).isEqualTo(3)
    }

    @Test
    fun `a failed microphone on turns nothing on at the next reconnect`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.connect()
        h.failsPublish = true
        assertThat(failureOf { h.transport.setMicrophone(true) }).isInstanceOf(TransportException.MicrophoneUnavailable::class.java)
        h.failsPublish = false

        h.fullReconnect()
        settle()
        assertThat(h.publishes).isEqualTo(1)
        assertThat(h.local.microphone).isNull()
    }

    @Test
    fun `a failed camera on turns nothing on at the next reconnect`() = runTest {
        val h = Harness(this)
        coEvery { h.local.mock.setCameraEnabled(any()) } answers {
            h.cameraEnables += firstArg<Boolean>()
            false
        }
        h.connect()
        assertThat(failureOf { h.transport.setCamera(true) }).isInstanceOf(TransportException.CameraUnavailable::class.java)

        h.fullReconnect()
        settle()
        assertThat(h.cameraEnables).containsExactly(true)
    }

    @Test
    fun `a wish made with no room is forgotten by the next connect`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.transport.setMicrophone(true)
        h.connect()

        h.fullReconnect()
        settle()
        assertThat(h.publishes).isEqualTo(0)
    }

    @Test
    fun `a microphone off is at once while the camera's publish is under way`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        val cameraLanded = CompletableDeferred<Boolean>()
        coEvery { h.local.mock.setCameraEnabled(true) } coAnswers { cameraLanded.await() }
        val camera = launch { h.transport.setCamera(true) }
        runCurrent()

        val off = launch { h.transport.setMicrophone(false) }
        runCurrent()
        assertThat(off.isCompleted).isTrue()
        assertThat(camera.isCompleted).isFalse()
        verify { track.enabled = false }
        assertThat(h.local.microphone?.muted).isTrue()
        cameraLanded.complete(true)
    }

    // K3c review L2, L3: a resume still publishing, then a hold for another call: the capture stays silent behind it
    @Test
    fun `an on still under way never turns the capture back on behind a silence asked since`() = runTest {
        val h = Harness(this)
        val track = mockk<LocalAudioTrack>(relaxed = true)
        h.connect()
        h.local.microphone = localPublication(track = track, isMuted = true)
        val unmuted = CompletableDeferred<Boolean>()
        coEvery { h.local.mock.setMicrophoneEnabled(true) } coAnswers { unmuted.await() }
        val on = launch { h.transport.setMicrophone(true) }
        runCurrent()

        h.transport.silenceMicrophone()
        verify { track.enabled = false }
        unmuted.complete(true)
        runCurrent()
        on.join()
        // The "on" landed after the silence: the track is left silent, never enabled
        verify(exactly = 0) { track.enabled = true }
    }

    // Hardening review: the silence may come from another thread. Arriving while an "on" sets its track, it waits for
    // that set and lands after it, so the track is left off; unguarded, the "on" decided before it would set the track on after.
    // A slow machine can only make this pass without the monitor, never fail with it
    @Test
    fun `a silence from another thread while an on sets its track leaves the track off`() = runTest {
        val h = Harness(this)
        val track = mockk<LocalAudioTrack>(relaxed = true)
        h.connect()
        h.local.microphone = localPublication(track = track, isMuted = true)
        coEvery { h.local.mock.setMicrophoneEnabled(true) } returns true
        val sets = Collections.synchronizedList(mutableListOf<Boolean>())
        var silence: Thread? = null
        every { track.enabled = any() } answers {
            val enabled = firstArg<Boolean>()
            if (enabled && silence == null) {
                silence = thread { h.transport.silenceMicrophone() }.apply { join(300) }
            }
            sets += enabled
        }
        h.transport.setMicrophone(true)
        silence!!.join()
        assertThat(sets.first()).isTrue()
        assertThat(sets.last()).isFalse()
    }

    @Test
    fun `a microphone off silences the track before it waits for anything`() = runTest {
        val h = Harness(this)
        val track = mockk<LocalAudioTrack>(relaxed = true)
        every { h.local.mock.getOrCreateDefaultAudioTrack() } returns track
        val published = CompletableDeferred<Boolean>()
        coEvery { h.local.mock.publishAudioTrack(any(), any(), any()) } coAnswers { published.await() }
        h.connect()
        val on = launch { h.transport.setMicrophone(true) }
        runCurrent()

        val off = launch { h.transport.setMicrophone(false) }
        runCurrent()
        // Its own publish holds the microphone's lock; the track is silent already
        assertThat(off.isCompleted).isFalse()
        verifyOrder {
            track.enabled = true
            track.enabled = false
        }
        published.complete(true)
        runCurrent()
        assertThat(on.isCompleted).isTrue()
        off.join()
    }

    @Test
    fun `a second Reconnected without RECONNECTING between waits for LiveKit again`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        h.fullReconnect()
        h.liveKitRepublishes(track, isMuted = false)
        settle()

        // LiveKit retried a full reconnect within one: its publications set aside again, no RECONNECTING seen
        h.local.microphone = null
        h.room.post(RoomEvent.Reconnected(anyRoom))
        runCurrent()
        assertThat(h.publishes).isEqualTo(1)
        h.liveKitRepublishes(track, isMuted = false)
        settle()
        assertThat(h.publishes).isEqualTo(1)
        assertThat(h.local.microphone?.muted).isFalse()
    }

    @Test
    fun `a second reconnect while LiveKit's republish is pending keeps waiting for it`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        h.fullReconnect()

        h.room.state.value = Room.State.RECONNECTING
        h.room.state.value = Room.State.CONNECTED
        h.room.post(RoomEvent.Reconnected(anyRoom))
        advanceTimeBy(30_000)
        runCurrent()
        assertThat(h.publishes).isEqualTo(1)

        h.liveKitRepublishes(track, isMuted = false)
        runCurrent()
        assertThat(h.publishes).isEqualTo(1)
        assertThat(h.local.microphone?.muted).isFalse()
    }

    @Test
    fun `a reported microphone converges without waiting for the camera`() = runTest {
        val h = Harness(this)
        val track = h.publishesMicrophone()
        h.publishesCamera()
        h.connect()
        h.transport.setMicrophone(true)
        h.transport.setCamera(true)

        h.room.state.value = Room.State.RECONNECTING
        h.local.microphone = null
        h.local.camera = null
        h.transport.setMicrophone(false)
        h.room.state.value = Room.State.CONNECTED
        h.room.post(RoomEvent.Reconnected(anyRoom))
        h.liveKitRepublishes(track, isMuted = false)
        runCurrent()
        // The camera's republish is still to come; the microphone's mute isn't held for it
        assertThat(h.local.microphone?.muted).isTrue()
    }

    @Test
    fun `a microphone LiveKit sets aside between our look and our publish isn't published`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.connect()
        var isFirstLook = true
        every { h.local.mock.getTrackPublication(Track.Source.MICROPHONE) } answers {
            // LiveKit begins a full reconnect in its own thread at this very moment
            if (isFirstLook) {
                isFirstLook = false
                h.room.state.value = Room.State.RECONNECTING
            }
            h.local.microphone
        }

        assertThat(failureOf { h.transport.setMicrophone(true) }).isNull()
        assertThat(h.publishes).isEqualTo(0)
    }

    @Test
    fun `what LiveKit republishes is read from LiveKit, not from our queued events`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.connect()
        h.transport.setMicrophone(true)
        h.transport.setMicrophone(false)
        // The unmute's own event, queued behind the mute, is handled last
        h.local.microphone?.let { h.room.post(RoomEvent.TrackUnmuted(anyRoom, it, h.local.mock)) }

        // Muted when it began: LiveKit skips it, so ours publishes it at once
        h.fullReconnect()
        runCurrent()
        assertThat(h.publishes).isEqualTo(2)
        assertThat(h.local.microphone?.muted).isTrue()
    }

    @Test
    fun `with no room nothing is published`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        assertThat(failureOf { h.transport.setMicrophone(true) }).isNull()
        settle()
        assertThat(h.publishes).isEqualTo(0)
    }

    @Test
    fun `nothing is published on a reconnect before the microphone was ever set`() = runTest {
        val h = Harness(this)
        h.publishesMicrophone()
        h.connect()
        h.room.post(RoomEvent.Reconnected(anyRoom))
        settle()
        assertThat(h.publishes).isEqualTo(0)
    }

    // endregion

    // region Camera (W7 § 5.3)

    @Test
    fun `a flip turns the camera to the other side by position, and our picture is mirrored only from the front`() = runTest {
        val h = Harness(this)
        h.connect()
        val camera = mockk<LocalVideoTrack>(relaxed = true) { every { options } returns LocalVideoTrackOptions(position = CameraPosition.FRONT) }
        h.local.camera = localPublication(sid = "TR_LOCAL_CAM", source = Track.Source.CAMERA, track = camera)
        assertThat(h.transport.snapshot().isFrontCamera).isTrue()

        h.transport.switchCamera()
        verify { camera.switchCamera(null, CameraPosition.BACK) }
        // LiveKit's options still say front until the back camera's first frame: the side we turned to counts
        assertThat(h.transport.snapshot().isFrontCamera).isFalse()

        h.transport.switchCamera()
        verify { camera.switchCamera(null, CameraPosition.FRONT) }
        assertThat(h.transport.snapshot().isFrontCamera).isTrue()

        // A new camera track (a rejoin) starts from its own options again
        val fresh = mockk<LocalVideoTrack>(relaxed = true) { every { options } returns LocalVideoTrackOptions(position = CameraPosition.BACK) }
        h.local.camera = localPublication(sid = "TR_LOCAL_CAM2", source = Track.Source.CAMERA, track = fresh)
        assertThat(h.transport.snapshot().isFrontCamera).isFalse()
    }

    @Test
    fun `the camera's first start takes 720p30 from the front, or 540p24 on the battery saver`() = runTest {
        val h = Harness(this)
        coEvery { h.local.mock.setCameraEnabled(any()) } returns true
        h.connect()

        h.transport.setCamera(true)
        assertThat(h.room.videoTrackCaptureDefaults.position).isEqualTo(CameraPosition.FRONT)
        assertThat(h.room.videoTrackCaptureDefaults.captureParams).isEqualTo(VideoCaptureParameter(1280, 720, 30))

        h.isPowerSave = true
        h.transport.setCamera(true)
        assertThat(h.room.videoTrackCaptureDefaults.captureParams).isEqualTo(VideoCaptureParameter(960, 540, 24))

        // Published already: LiveKit reuses its track, the options are left alone
        val untouched = LocalVideoTrackOptions()
        h.room.videoTrackCaptureDefaults = untouched
        h.local.camera = localPublication()
        h.transport.setCamera(true)
        assertThat(h.room.videoTrackCaptureDefaults).isSameInstanceAs(untouched)
    }

    @Test
    fun `a refused camera or a missing permission is CameraUnavailable`() = runTest {
        val h = Harness(this)
        h.connect()
        coEvery { h.local.mock.setCameraEnabled(true) } returns false
        assertThat(failureOf { h.transport.setCamera(true) }).isInstanceOf(TransportException.CameraUnavailable::class.java)

        coEvery { h.local.mock.setCameraEnabled(true) } throws SecurityException("CAMERA")
        assertThat(failureOf { h.transport.setCamera(true) }).isInstanceOf(TransportException.CameraUnavailable::class.java)
    }

    @Test
    fun `a camera turned off during a reconnect stops capturing at once, and is muted once LiveKit republishes it`() = runTest {
        val h = Harness(this)
        val track = h.publishesCamera()
        h.connect()
        h.transport.setCamera(true)

        h.room.state.value = Room.State.RECONNECTING
        h.local.camera = null
        h.transport.setCamera(false)
        verify { track.stopCapture() }
        assertThat(h.cameraEnables).containsExactly(true)

        h.room.state.value = Room.State.CONNECTED
        h.room.post(RoomEvent.Reconnected(anyRoom))
        // LiveKit republishes it live, as it was when the reconnect began
        h.liveKitRepublishesCamera(track, isMuted = false)
        runCurrent()
        assertThat(h.local.camera?.muted).isTrue()
        assertThat(h.cameraEnables).containsExactly(true, false).inOrder()
    }

    @Test
    fun `a camera turned off and on while LiveKit's republish is pending is enabled once, on LiveKit's publication`() = runTest {
        val h = Harness(this)
        val track = h.publishesCamera()
        h.connect()
        h.transport.setCamera(true)
        h.fullReconnect()

        h.transport.setCamera(false)
        h.transport.setCamera(true)
        assertThat(h.cameraEnables).containsExactly(true)
        assertThat(h.local.camera).isNull()

        h.liveKitRepublishesCamera(track, isMuted = false)
        settle()
        // The capture stopped meanwhile starts again; no second publication
        assertThat(h.cameraEnables).containsExactly(true, true).inOrder()
        assertThat(h.local.camera?.muted).isFalse()
    }

    @Test
    fun `a camera LiveKit sets aside between our look and our publish isn't published`() = runTest {
        val h = Harness(this)
        h.publishesCamera()
        h.connect()
        var isFirstLook = true
        every { h.local.mock.getTrackPublication(Track.Source.CAMERA) } answers {
            // LiveKit begins a full reconnect in its own thread at this very moment
            if (isFirstLook) {
                isFirstLook = false
                h.room.state.value = Room.State.RECONNECTING
            }
            h.local.camera
        }

        assertThat(failureOf { h.transport.setCamera(true) }).isNull()
        assertThat(h.cameraEnables).isEmpty()
    }

    @Test
    fun `a camera republish LiveKit never reports is given up past its deadline`() = runTest {
        val h = Harness(this)
        h.publishesCamera()
        h.connect()
        h.transport.setCamera(true)
        h.fullReconnect()

        advanceTimeBy(44_000)
        runCurrent()
        assertThat(h.cameraEnables).containsExactly(true)
        advanceTimeBy(2_000)
        runCurrent()
        assertThat(h.cameraEnables).containsExactly(true, true).inOrder()
        assertThat(h.local.camera?.muted).isFalse()
    }

    @Test
    fun `a camera republish LiveKit lost, matched by its track, leaves the camera to ours`() = runTest {
        val h = Harness(this)
        val track = h.publishesCamera()
        h.connect()
        h.transport.setCamera(true)
        h.fullReconnect()
        runCurrent()

        h.room.post(RoomEvent.TrackPublicationFailed(anyRoom, track, h.local.mock, TrackException.PublishException("lost")))
        runCurrent()
        assertThat(h.cameraEnables).containsExactly(true, true).inOrder()
    }

    @Test
    fun `a camera stopped during a reconnect LiveKit never republishes starts again when turned on`() = runTest {
        val h = Harness(this)
        val track = h.publishesCamera()
        h.connect()
        h.transport.setCamera(true)
        h.room.state.value = Room.State.RECONNECTING
        h.local.camera = null
        h.transport.setCamera(false)
        h.room.state.value = Room.State.CONNECTED
        h.room.post(RoomEvent.Reconnected(anyRoom))
        settle()
        // Off, and LiveKit never republished it: nothing to do
        assertThat(h.cameraEnables).containsExactly(true)

        h.transport.setCamera(true)
        assertThat(h.cameraEnables).containsExactly(true, true).inOrder()
        assertThat(h.local.camera?.muted).isFalse()
        verify { track.stopCapture() }
    }

    // endregion

    // region Keys (K1–K3 § 2)

    @Test
    fun `a key is installed at its index, then the senders move after the provider`() = runTest {
        val h = Harness(this)
        val manager = mockk<E2EEManager>(relaxed = true)
        var providerIndexWhenMoved: Int? = null
        every { manager.setSenderKeyIndex(any()) } answers { providerIndexWhenMoved = h.keys?.getLatestKeyIndex(OWN) }
        h.room.e2eeManager = manager
        val key = ByteArray(16) { (0x80 + it).toByte() }

        assertThat(h.transport.installKey(SpiralRtcKey(OWN, 7, key))).isTrue()
        assertThat(h.keys?.getLatestKeyIndex(OWN)).isEqualTo(0)
        h.transport.moveSenders(7)

        assertThat(h.native.keys.single().key).isEqualTo(key)
        verify { manager.setSenderKeyIndex(7) }
        // A track published in between starts at the new index too
        assertThat(providerIndexWhenMoved).isEqualTo(7)
    }

    @Test
    fun `a key the native provider refuses is reported`() = runTest {
        val h = Harness(this)
        h.native.result = false
        assertThat(h.transport.installKey(SpiralRtcKey(PEER, 1, ByteArray(16)))).isFalse()
    }

    @Test
    fun `an unencrypted call ignores keys and moves nothing`() = runTest {
        val h = Harness(this, isEncrypted = false)
        val manager = mockk<E2EEManager>(relaxed = true)
        h.room.e2eeManager = manager
        assertThat(h.transport.installKey(SpiralRtcKey(PEER, 1, ByteArray(16)))).isTrue()
        h.transport.moveSenders(1)
        assertThat(h.native.keys).isEmpty()
        verify(exactly = 0) { manager.setSenderKeyIndex(any()) }
    }

    // endregion

    // region Subscriptions and layers (W7 § 4.5)

    @Test
    fun `the walk subscribes only what the plan allows, and asks LiveKit only for changes`() = runTest {
        val h = Harness(this)
        val peerMicrophone = TestPublication("TR_PM")
        val strangerMicrophone = TestPublication("TR_SM")
        h.room.remoteParticipants = listOf(remoteParticipant(PEER, peerMicrophone), remoteParticipant(OTHER, strangerMicrophone))

        assertThat(h.transport.applySubscriptions(plan(authorized = setOf(PEER)))).isTrue()
        assertThat(peerMicrophone.subscribeCalls).containsExactly(true)
        assertThat(strangerMicrophone.subscribeCalls).isEmpty()

        assertThat(h.transport.applySubscriptions(plan(authorized = setOf(PEER)))).isTrue()
        assertThat(peerMicrophone.subscribeCalls).containsExactly(true)

        // Revoked
        assertThat(h.transport.applySubscriptions(plan(authorized = emptySet()))).isTrue()
        assertThat(peerMicrophone.subscribeCalls).containsExactly(true, false).inOrder()
    }

    @Test
    fun `a subscription counts once its track arrives, and one not allowed to us counts at once`() = runTest {
        val h = Harness(this)
        val microphone = TestPublication("TR_PM").apply { hasTrack = false }
        val forbidden = TestPublication("TR_F").apply { isAllowed = false }
        h.room.remoteParticipants = listOf(remoteParticipant(PEER, microphone, forbidden))

        assertThat(h.transport.applySubscriptions(plan(authorized = setOf(PEER)))).isFalse()
        microphone.hasTrack = true
        assertThat(h.transport.applySubscriptions(plan(authorized = setOf(PEER)))).isTrue()
        assertThat(microphone.subscribeCalls).containsExactly(true)
    }

    @Test
    fun `an excluded track of an authorised identity stays unsubscribed`() = runTest {
        val h = Harness(this)
        val camera = TestPublication("TR_V", name = "", kind = Track.Kind.VIDEO, source = Track.Source.CAMERA)
        val microphone = TestPublication("TR_PM")
        h.room.remoteParticipants = listOf(remoteParticipant(PEER, camera, microphone))

        assertThat(h.transport.applySubscriptions(plan(authorized = setOf(PEER), visibleVideo = emptySet()))).isTrue()
        assertThat(camera.subscribeCalls).isEmpty()
        assertThat(microphone.subscribeCalls).containsExactly(true)
    }

    @Test
    fun `a subscribed video gets another layer then its own, and again only when the plan changes it`() = runTest {
        val h = Harness(this)
        val camera = TestPublication("TR_V", name = "", kind = Track.Kind.VIDEO, source = Track.Source.CAMERA)
        h.room.remoteParticipants = listOf(remoteParticipant(PEER, camera))

        h.transport.applySubscriptions(plan(authorized = setOf(PEER)))
        assertThat(camera.qualities).containsExactly(VideoQuality.LOW, VideoQuality.HIGH).inOrder()

        h.transport.applySubscriptions(plan(authorized = setOf(PEER)))
        assertThat(camera.qualities).hasSize(2)

        // Somebody else on a group's stage: the strip's lowest layer
        h.transport.applySubscriptions(plan(authorized = setOf(PEER), staged = setOf(OTHER)))
        assertThat(camera.qualities.drop(2)).containsExactly(VideoQuality.MEDIUM, VideoQuality.LOW).inOrder()
    }

    @Test
    fun `a video's layer is asked when its track arrives, and again after a full reconnect`() = runTest {
        val h = Harness(this)
        val camera = TestPublication("TR_V", name = "", kind = Track.Kind.VIDEO, source = Track.Source.CAMERA).apply { hasTrack = false }
        val peer = remoteParticipant(PEER, camera)
        h.room.remoteParticipants = listOf(peer)

        // LiveKit ignores a layer for a track not there yet
        h.transport.applySubscriptions(plan(authorized = setOf(PEER)))
        assertThat(camera.qualities).isEmpty()

        camera.hasTrack = true
        h.room.post(RoomEvent.TrackSubscribed(anyRoom, mockk(relaxed = true), camera.mock, peer))
        assertThat(camera.qualities).containsExactly(VideoQuality.LOW, VideoQuality.HIGH).inOrder()

        // Every publication is new after a full reconnect: the walk asks again
        h.room.post(RoomEvent.Reconnected(anyRoom))
        h.transport.applySubscriptions(plan(authorized = setOf(PEER)))
        assertThat(camera.qualities).containsExactly(VideoQuality.LOW, VideoQuality.HIGH, VideoQuality.LOW, VideoQuality.HIGH).inOrder()
    }

    @Test
    fun `layers count subscribed video publications, not identities`() = runTest {
        val h = Harness(this)
        val cameras = (1..2).map { TestPublication("TR_V$it", name = "", kind = Track.Kind.VIDEO, source = Track.Source.CAMERA) }
        val agentMicrophone = TestPublication("TR_AM")
        h.room.remoteParticipants = cameras.mapIndexed { i, camera -> remoteParticipant("@p$i:example.org:D", camera) } +
            remoteParticipant(AGENT, agentMicrophone, kind = Participant.Kind.AGENT)

        // Three authorised identities, two videos: the top layer for both (an audio-only agent isn't a tile, iOS audit C7)
        h.transport.applySubscriptions(plan(authorized = cameras.indices.map { "@p$it:example.org:D" }.toSet() + AGENT))
        cameras.forEach { assertThat(it.qualities.last()).isEqualTo(VideoQuality.HIGH) }
    }

    // endregion

    // region Options and release

    // Check of a fix: a WebRTC library or class missing is an Error, not an Exception
    @Test
    fun `encoders that can't be read give none, so VP8, a missing library included, a cancellation going on`() {
        assertThat(LiveKitCallTransport.encoderCodecs { throw UnsatisfiedLinkError("no lib") }).isEmpty()
        assertThat(LiveKitCallTransport.encoderCodecs { throw NoClassDefFoundError("no class") }).isEmpty()
        assertThat(LiveKitCallTransport.encoderCodecs { throw IllegalStateException("broken") }).isEmpty()
        assertThat(LiveKitCallTransport.encoderCodecs { listOf("VP8", "H264") }).containsExactly("VP8", "H264")
        val cancelled = try {
            LiveKitCallTransport.encoderCodecs { throw CancellationException("stopped") }
            null
        } catch (e: CancellationException) {
            e
        }
        assertThat(cancelled).isNotNull()
    }

    // Staging run, 2026-12-03: asked for H264 without an H264 encoder, LiveKit sent VP8 announced as H264 and no peer saw it
    @Test
    fun `video goes out as H264 only where an encoder makes it, else as VP8`() {
        assertThat(publishedVideoCodec(listOf("VP8", "H264", "VP9"))).isEqualTo("h264")
        assertThat(publishedVideoCodec(listOf("VP8", "VP9", "AV1"))).isEqualTo("vp8")
        assertThat(publishedVideoCodec(emptyList())).isEqualTo("vp8")
    }

    @Test
    fun `the room's options are the contract's`() {
        val keys = SpiralKeyProvider(OWN, FakeFrameCryptorKeyProvider())
        val options = spiralRoomOptions(keys, "h264")
        assertThat(options.e2eeOptions?.keyProvider).isSameInstanceAs(keys)
        assertThat(options.adaptiveStream).isFalse()
        assertThat(options.dynacast).isTrue()
        val video = options.videoTrackPublishDefaults
        assertThat(video?.simulcast).isTrue()
        assertThat(video?.videoCodec).isEqualTo("h264")
        assertThat(video?.backupCodec).isNull()
        assertThat(video?.degradationPreference).isEqualTo(RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE)

        assertThat(spiralRoomOptions(null, "vp8").e2eeOptions).isNull()
        assertThat(spiralLiveKitOverrides().audioOptions?.audioHandler).isInstanceOf(NoAudioHandler::class.java)
        assertThat(spiralConnectOptions().autoSubscribe).isFalse()
    }

    @Test
    fun `release frees the room before the keys, and ends the events`() = runTest {
        val h = Harness(this)
        var disposalsWhenRoomReleased: Int? = null
        h.room.onRelease = { disposalsWhenRoomReleased = h.native.disposals }

        h.transport.release()
        runCurrent()

        assertThat(h.room.calls).containsExactly("release")
        assertThat(disposalsWhenRoomReleased).isEqualTo(0)
        assertThat(h.native.disposals).isEqualTo(1)
        assertThat(h.collector?.isCompleted).isTrue()
    }

    @Test
    fun `the keys are closed even when freeing the room throws`() = runTest {
        val h = Harness(this)
        h.room.onRelease = { throw IllegalStateException("released twice") }

        val thrown = try {
            h.transport.release()
            null
        } catch (e: IllegalStateException) {
            e
        }

        assertThat(thrown).isNotNull()
        assertThat(h.native.disposals).isEqualTo(1)
    }

    // endregion

    /** advanceUntilIdle leaves the background scope's work alone: time is moved past the microphone's looks instead. */
    private fun TestScope.settle() {
        advanceTimeBy(2.minutes)
        runCurrent()
    }

    private fun Harness.connectionChanges() = events.filterIsInstance<TransportEvent.Connection>().map { it.state }

    private fun Harness.heldIdentities() = transport.snapshot().participants.filter { it.isOnHold }.map { it.identity }

    /** Mocked: its constructor names a protobuf type LiveKit keeps off our compile classpath. */
    private fun hold(participant: RemoteParticipant?, json: String, topic: String = "spiral.hold"): RoomEvent.DataReceived = mockk {
        every { data } returns json.toByteArray()
        every { this@mockk.participant } returns participant
        every { this@mockk.topic } returns topic
    }

    private fun e2ee(participant: RemoteParticipant, publication: TestPublication, state: E2EEState) =
        RoomEvent.TrackE2EEStateEvent(anyRoom, mockk(relaxed = true), publication.mock, participant, state)

    private fun plan(
        authorized: Set<String>,
        visibleVideo: Set<String> = authorized,
        staged: Set<String> = emptySet(),
    ) = SubscriptionPlan(
        authorizedIdentities = authorized,
        publications = emptySet(),
        channel = ListeningChannel.Original,
        staleTranslationTracks = emptySet(),
        visibleVideoIdentities = visibleVideo,
        stagedVideoIdentities = staged,
        userIdByIdentity = emptyMap(),
        ownUserId = "@me:example.org",
    )

    /** A transport over a fake room, its events collected as they come (or from [startCollecting] on). */
    private class Harness(private val testScope: TestScope, isEncrypted: Boolean = true, collectEagerly: Boolean = true) {
        val local = TestLocalParticipant(OWN)
        val room = FakeLiveKitRoom(local.mock)
        val native = FakeFrameCryptorKeyProvider()
        val keys = if (isEncrypted) SpiralKeyProvider(OWN, native) else null
        var isPowerSave = false
        val transport = LiveKitCallTransport(
            room = room,
            ownIdentity = OWN,
            keys = keys,
            scope = testScope.backgroundScope,
            ioDispatcher = UnconfinedTestDispatcher(testScope.testScheduler),
            isPowerSaveMode = { isPowerSave },
            callbackDispatcher = Dispatchers.Unconfined,
        )
        val events = mutableListOf<TransportEvent>()
        var collector: Job? = null

        /** Microphone publishes counted, each one making the publication. */
        var publishes = 0
        var failsPublish = false
        val cameraEnables = mutableListOf<Boolean>()

        init {
            if (collectEagerly) startCollecting()
        }

        fun startCollecting() {
            collector = testScope.backgroundScope.launch(UnconfinedTestDispatcher(testScope.testScheduler), start = CoroutineStart.UNDISPATCHED) {
                transport.events.collect { events += it }
            }
        }

        suspend fun connect() = transport.connect(credentials())

        suspend fun connectFailure(): Throwable? = failureOf { transport.connect(credentials()) }

        /**
         * Our publishes make the publication, as LiveKit's would; like LiveKit's they fail with no room to publish into, or
         * with the track published already (LiveKit then stops it).
         */
        fun publishesMicrophone(options: CapturingSlot<AudioTrackPublishOptions> = slot()): LocalAudioTrack {
            val track = mockk<LocalAudioTrack>(relaxed = true)
            every { local.mock.getOrCreateDefaultAudioTrack() } returns track
            coEvery { local.mock.publishAudioTrack(any(), capture(options), any()) } answers {
                publishes++
                val canPublish = !failsPublish && room.state.value == Room.State.CONNECTED && local.microphone == null
                if (canPublish) local.microphone = localPublication(track = track)
                canPublish
            }
            return track
        }

        /** LiveKit sets our publications aside for a full reconnect, and is connected again: its republish is to come. */
        fun fullReconnect() {
            room.state.value = Room.State.RECONNECTING
            local.microphone = null
            local.camera = null
            room.state.value = Room.State.CONNECTED
            room.post(RoomEvent.Reconnected(anyRoom))
        }

        /** Our camera, as LiveKit's `setCameraEnabled`: the first "on" publishes, later ones unmute; every call is counted. */
        fun publishesCamera(): LocalVideoTrack {
            val track = mockk<LocalVideoTrack>(relaxed = true)
            coEvery { local.mock.setCameraEnabled(any()) } answers {
                val isOn = firstArg<Boolean>()
                cameraEnables += isOn
                val camera = local.camera
                if (camera != null) {
                    camera.muted = !isOn
                } else if (isOn && room.state.value == Room.State.CONNECTED) {
                    local.camera = localPublication(sid = "TR_LOCAL_CAM", source = Track.Source.CAMERA, track = track)
                }
                true
            }
            return track
        }

        fun liveKitRepublishesCamera(track: LocalVideoTrack, isMuted: Boolean) {
            val publication = localPublication(sid = "TR_LOCAL_CAM", source = Track.Source.CAMERA, track = track, isMuted = isMuted)
            local.camera = publication
            room.post(RoomEvent.TrackPublished(anyRoom, publication, local.mock))
        }

        /** LiveKit's own republish of the microphone lands. */
        fun liveKitRepublishes(track: LocalAudioTrack, isMuted: Boolean) {
            val publication = localPublication(track = track, isMuted = isMuted)
            local.microphone = publication
            room.post(RoomEvent.TrackPublished(anyRoom, publication, local.mock))
        }
    }

    private companion object {
        const val OWN = "@me:example.org:DEVICE"
        const val PEER = "@peer:example.org:PEERDEVICE"
        const val OTHER = "@other:example.org:OTHERDEVICE"
        const val AGENT = "@assistant-1:example.org:AGENT"

        fun credentials(identity: String = OWN) = SpiralRtcCredentials(url = "wss://sfu.example.org", token = "TOKEN", identity = identity)
    }
}

/** The transport's own failure, or null: anything else thrown fails the test as it is. */
private suspend fun failureOf(block: suspend () -> Unit): TransportException? = try {
    block()
    null
} catch (e: TransportException) {
    e
}
