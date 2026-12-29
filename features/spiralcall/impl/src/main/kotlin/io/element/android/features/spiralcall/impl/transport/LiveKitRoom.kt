/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import io.livekit.android.AudioOptions
import io.livekit.android.ConnectOptions
import io.livekit.android.LiveKitOverrides
import io.livekit.android.RoomOptions
import io.livekit.android.audio.NoAudioHandler
import io.livekit.android.e2ee.E2EEManager
import io.livekit.android.e2ee.E2EEOptions
import io.livekit.android.events.RoomEvent
import io.livekit.android.renderer.SurfaceViewRenderer
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.participant.AudioTrackPublishDefaults
import io.livekit.android.room.participant.LocalParticipant
import io.livekit.android.room.participant.RemoteParticipant
import io.livekit.android.room.participant.VideoTrackPublishDefaults
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.VideoCaptureParameter
import io.livekit.android.room.track.VideoCodec
import io.livekit.android.util.flow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import livekit.org.webrtc.RtpParameters

/**
 * What [LiveKitCallTransport] uses of LiveKit's [Room], one to one. A seam for the tests only: a [Room] can't be made
 * without WebRTC's native library, and its state flows are read through property delegates a mock doesn't have.
 */
internal interface LiveKitRoom {
    /** Set before each event about it is posted (W7 § 4.8): the order of connection changes comes from here. */
    val state: StateFlow<Room.State>

    /**
     * A lost connection on its way back (Spiral's fork), from the first attempt until media and signal are both there. All through
     * a resume `state` stays CONNECTED and no event is posted (K1–K3 § 0.1); during a full reconnect it may say CONNECTED early.
     */
    val isResuming: StateFlow<Boolean>
    val events: Flow<RoomEvent>
    val localParticipant: LocalParticipant
    val remoteParticipants: Collection<RemoteParticipant>

    /** One per connection, over the same key provider. */
    val e2eeManager: E2EEManager?
    var videoTrackCaptureDefaults: LocalVideoTrackOptions
    val audioTrackPublishDefaults: AudioTrackPublishDefaults
    suspend fun connect(url: String, token: String, options: ConnectOptions)

    /** Readies a renderer for this room's video (its EGL context). */
    fun initVideoRenderer(renderer: SurfaceViewRenderer)

    /** The same for a picture drawn inside the view tree (a small one over another, clipped to its rounded corners). */
    fun initVideoRenderer(renderer: TextureViewRenderer)

    /** Blocks its thread (`runBlocking` inside). */
    fun disconnect()

    /** Blocks its thread. A released room can't connect again. */
    fun release()
}

internal class LiveKitRoomAdapter(private val room: Room) : LiveKitRoom {
    override val state: StateFlow<Room.State> = room::state.flow
    override val isResuming: StateFlow<Boolean> = room::isResuming.flow
    override val events: Flow<RoomEvent> = room.events.events
    override val localParticipant: LocalParticipant get() = room.localParticipant
    override val remoteParticipants: Collection<RemoteParticipant> get() = room.remoteParticipants.values
    override val e2eeManager: E2EEManager? get() = room.e2eeManager
    override var videoTrackCaptureDefaults: LocalVideoTrackOptions
        get() = room.videoTrackCaptureDefaults
        set(value) {
            room.videoTrackCaptureDefaults = value
        }
    override val audioTrackPublishDefaults: AudioTrackPublishDefaults get() = room.audioTrackPublishDefaults

    override suspend fun connect(url: String, token: String, options: ConnectOptions) {
        room.connect(url, token, options)
    }

    override fun initVideoRenderer(renderer: SurfaceViewRenderer) = room.initVideoRenderer(renderer)

    override fun initVideoRenderer(renderer: TextureViewRenderer) = room.initVideoRenderer(renderer)

    override fun disconnect() = room.disconnect()

    override fun release() = room.release()
}

/**
 * The room's options (K1–K3 § 4.4, W7 § 5.3). [keys] null: an unencrypted room, no E2EE at all. Never a backup codec: its
 * sender would have no cryptor (K1–K3 § 0.7). [videoCodec]: [publishedVideoCodec].
 */
internal fun spiralRoomOptions(keys: SpiralKeyProvider?, videoCodec: String) = RoomOptions(
    adaptiveStream = false,
    dynacast = true,
    // Passed, or E2EEOptions would build LiveKit's own String-keyed provider
    e2eeOptions = keys?.let { E2EEOptions(keyProvider = it) },
    videoTrackPublishDefaults = VideoTrackPublishDefaults(
        simulcast = true,
        videoCodec = videoCodec,
        backupCodec = null,
        degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE,
    ),
)

/**
 * H264 when this phone can encode it, as the iPhone publishes; else VP8 (K1–K3 § 0.7: only these two). LiveKit announces the
 * codec it is asked for whatever the encoder makes: asked for H264 where no encoder has it (an emulator, some phones), it
 * sent VP8 announced as H264, the SFU found no codec for it ("could not find codec for webrtc receiver") and no peer ever saw
 * the video. [encoderCodecs]: the names the hardware encoder factory LiveKit uses offers (H264 comes only from hardware).
 */
internal fun publishedVideoCodec(encoderCodecs: Collection<String>): String =
    if (encoderCodecs.any { it.equals(VideoCodec.H264.codecName, ignoreCase = true) }) VideoCodec.H264.codecName else VideoCodec.VP8.codecName

/** Audio routes and focus are ours (W7 § 5.5): LiveKit's own handler would pick devices and fight our register. */
internal fun spiralLiveKitOverrides() = LiveKitOverrides(audioOptions = AudioOptions(audioHandler = NoAudioHandler()))

/**
 * Nothing subscribed until the plan says so (W7 § 4.5). `singlePeerConnection` is off, which LiveKit 2.32 no longer does by
 * itself: its fallback eats the 404 (B3), and every check of the calls was made on the two connections.
 */
internal fun spiralConnectOptions() = ConnectOptions(autoSubscribe = false, singlePeerConnection = false)

/** The front camera at 720p30, or 540p24 when the battery saver is on: read at each camera start (W7 § 5.3). */
internal fun spiralCameraCapture(isPowerSaveMode: Boolean) = LocalVideoTrackOptions(
    position = CameraPosition.FRONT,
    captureParams = if (isPowerSaveMode) VideoCaptureParameter(960, 540, 24) else VideoCaptureParameter(1280, 720, 30),
)
