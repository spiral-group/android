/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import io.livekit.android.ConnectOptions
import io.livekit.android.e2ee.E2EEManager
import io.livekit.android.events.RoomEvent
import io.livekit.android.room.Room
import io.livekit.android.room.participant.AudioTrackPublishDefaults
import io.livekit.android.room.participant.LocalParticipant
import io.livekit.android.room.participant.RemoteParticipant
import io.livekit.android.room.track.LocalVideoTrackOptions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A room as LiveKit's would behave for the transport: [state] and [isResuming] as flows, events posted by the test with
 * [post], a connect that by default lands connected under [connectedIdentity].
 */
internal class FakeLiveKitRoom(
    override val localParticipant: LocalParticipant,
) : LiveKitRoom {
    override val state = MutableStateFlow(Room.State.DISCONNECTED)
    override val isResuming = MutableStateFlow(false)
    private val posted = MutableSharedFlow<RoomEvent>(extraBufferCapacity = 64)
    override val events: Flow<RoomEvent> = posted
    override var remoteParticipants: Collection<RemoteParticipant> = emptyList()
    override var e2eeManager: E2EEManager? = null
    override var videoTrackCaptureDefaults = LocalVideoTrackOptions()
    override val audioTrackPublishDefaults = AudioTrackPublishDefaults()

    /** What the room did, in order: `connect`, `disconnect`, `release`. */
    val calls = mutableListOf<String>()
    var connectOptions: ConnectOptions? = null

    /** The connect's behaviour; by default it lands connected. */
    var onConnect: suspend () -> Unit = { state.value = Room.State.CONNECTED }

    /** Called where the real room blocks its thread. */
    var onRelease: () -> Unit = {}

    fun post(event: RoomEvent) {
        check(posted.tryEmit(event)) { "nobody listens" }
    }

    override suspend fun connect(url: String, token: String, options: ConnectOptions) {
        calls += "connect"
        connectOptions = options
        onConnect()
    }

    override fun initVideoRenderer(renderer: io.livekit.android.renderer.SurfaceViewRenderer) = Unit

    override fun initVideoRenderer(renderer: io.livekit.android.renderer.TextureViewRenderer) = Unit

    override fun disconnect() {
        calls += "disconnect"
        state.value = Room.State.DISCONNECTED
    }

    override fun release() {
        calls += "release"
        onRelease()
    }
}
